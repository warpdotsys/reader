package com.htmake.reader.license

import com.htmake.reader.config.AppConfig
import com.htmake.reader.utils.SpringContextUtils
import com.htmake.reader.utils.getWorkDir
import io.vertx.core.json.JsonObject
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID

data class DeviceIdentity(
    val deviceId: String,
    val publicKeySpkiBase64: String,
    val keyFile: File
)

/**
 * 本机设备身份：首次需要时生成 Ed25519 密钥对，私钥持久化保存，
 * 对外的设备指纹是 `dk-` + SPKI 公钥 SHA-256 的 base64url。
 *
 * 容器部署时需要把 workDir/storage 或 `reader.app.licenseDeviceKeyPath`
 * 指向持久卷 / Secret，否则容器重建后设备指纹会变化。
 */
object DeviceIdentityProvider {

    private const val FILE_VERSION = 1
    private const val MAX_FILE_BYTES = 16_384
    private val lock = Any()

    @Volatile
    private var cached: Pair<String, DeviceIdentity>? = null

    fun getOrCreate(): DeviceIdentity {
        val appConfig = runCatching {
            SpringContextUtils.getBean("appConfig", AppConfig::class.java)
        }.getOrNull()
        val configured = appConfig?.licenseDeviceKeyPath?.trim().orEmpty()
        val file = if (configured.isNotEmpty()) {
            File(configured)
        } else {
            File(getWorkDir("storage", "license", "device.key"))
        }
        return loadOrCreate(file)
    }

    fun loadOrCreate(file: File): DeviceIdentity {
        val canonical = file.canonicalFile
        synchronized(lock) {
            val current = cached
            if (current != null && current.first == canonical.path && canonical.isFile) {
                return current.second
            }
            val identity = if (canonical.isFile && canonical.length() > 0L) {
                loadExisting(canonical)
            } else {
                createNew(canonical)
            }
            cached = canonical.path to identity
            return identity
        }
    }

    private fun loadExisting(file: File): DeviceIdentity {
        if (file.length() > MAX_FILE_BYTES) throw IllegalArgumentException("设备私钥文件过大")
        val obj = try {
            JsonObject(file.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            throw IllegalArgumentException("设备私钥文件无法解析")
        }
        if (obj.getInteger("v", 0) != FILE_VERSION || obj.getString("algorithm") != "Ed25519") {
            throw IllegalArgumentException("设备私钥文件版本或算法不支持")
        }
        val privateB64 = obj.getString("privateKeyPkcs8Base64") ?: throw IllegalArgumentException("设备私钥文件缺少私钥")
        val publicB64 = obj.getString("publicKeySpkiBase64") ?: throw IllegalArgumentException("设备私钥文件缺少公钥")
        val storedId = obj.getString("deviceId") ?: throw IllegalArgumentException("设备私钥文件缺少设备指纹")
        val privateBytes = decodeBase64(privateB64, "设备私钥")
        val publicBytes = decodeBase64(publicB64, "设备公钥")
        val privateKey = try {
            KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(privateBytes))
        } catch (_: Exception) {
            throw IllegalArgumentException("设备私钥无法解析")
        }
        val publicKey = try {
            KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(publicBytes))
        } catch (_: Exception) {
            throw IllegalArgumentException("设备公钥无法解析")
        }
        val probe = "reader-device-identity-check".toByteArray(Charsets.UTF_8)
        val pairValid = try {
            val signer = Signature.getInstance("Ed25519").run {
                initSign(privateKey)
                update(probe)
                sign()
            }
            Signature.getInstance("Ed25519").run {
                initVerify(publicKey)
                update(probe)
                verify(signer)
            }
        } catch (_: Exception) {
            false
        }
        if (!pairValid) throw IllegalArgumentException("设备私钥与公钥不匹配")
        val computedId = fingerprint(publicBytes)
        if (computedId != storedId) throw IllegalArgumentException("设备指纹与公钥不一致")
        return DeviceIdentity(computedId, publicB64, file)
    }

    private fun createNew(file: File): DeviceIdentity {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("无法创建设备密钥目录：${parent.absolutePath}")
        }
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val privateDer = pair.private.encoded
        val publicDer = pair.public.encoded
        val publicB64 = Base64.getEncoder().encodeToString(publicDer)
        val deviceId = fingerprint(publicDer)
        val payload = JsonObject()
            .put("v", FILE_VERSION)
            .put("algorithm", "Ed25519")
            .put("privateKeyPkcs8Base64", Base64.getEncoder().encodeToString(privateDer))
            .put("publicKeySpkiBase64", publicB64)
            .put("deviceId", deviceId)
            .put("createdAt", System.currentTimeMillis())
            .encodePrettily() + "\n"
        val temp = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            Files.write(
                temp.toPath(),
                payload.toByteArray(Charsets.UTF_8),
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
            )
            restrictPermissions(temp)
            try {
                Files.move(temp.toPath(), file.toPath())
            } catch (_: FileAlreadyExistsException) {
                temp.delete()
                return loadExisting(file)
            }
            restrictPermissions(file)
        } catch (e: Exception) {
            temp.delete()
            if (file.isFile && file.length() > 0L) return loadExisting(file)
            throw e
        }
        return DeviceIdentity(deviceId, publicB64, file)
    }

    private fun restrictPermissions(file: File) {
        runCatching {
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
    }

    private fun decodeBase64(value: String, label: String): ByteArray {
        return try {
            Base64.getDecoder().decode(value.trim())
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("$label 编码错误")
        }
    }

    private fun fingerprint(spkiDer: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(spkiDer)
        return "dk-" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}
