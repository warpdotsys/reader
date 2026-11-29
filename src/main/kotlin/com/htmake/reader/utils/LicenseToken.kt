package com.htmake.reader.utils

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Mac

/**
 * 离线许可证令牌：签发与验签。
 *
 * 设计目标：
 *   1. 不依赖任何外部服务。原实现 checkLicense 会去连 r.htmake.com，
 *      相当于每个部署都要向第三方报备，这在自托管场景不可接受。
 *   2. 私钥只在签发端，jar 里只有公钥。原实现把 generateKeys、generateLicense
 *      和验签放在同一个包里，还带一个硬编码的 key，等于谁都能签发。
 *   3. 令牌自带全部信息，验签只看公钥和当前时间，不需要联网。
 *
 * 格式（全部 URL-safe Base64，中间用点分隔）：
 *   <payloadB64>.<sigB64>
 * payload 是 UTF-8 的 JSON，字段见 [LicensePayload]。
 *
 * 算法用 Ed25519：
 *   - JDK 15+ 原生支持，我们跑 JDK 21，不需要引第三方库
 *   - 密钥短（公钥 32 字节、签名 64 字节），令牌不会很长
 *   - 抗滥用性强，没有 RSA 的参数配置陷阱
 */
object LicenseToken {

    private const val ALG = "Ed25519"
    private const val SEP = '.'

    /**
     * 许可证里携带的信息
     *
     * 字段命名刻意与旧 License 对齐，便于迁移时直接映射。
     */
    data class LicensePayload(
        /** 绑定域名；"*" 表示不限制 */
        val host: String = "*",
        /** 用户数上限；0 表示不限 */
        val userMaxLimit: Int = 0,
        /** 到期时间戳（毫秒）；0 表示永久 */
        val expiredAt: Long = 0L,
        /** 是否开放 API */
        val openApi: Boolean = false,
        /** 简易网页版到期时间戳；0 表示跟随主到期时间 */
        val simpleWebExpiredAt: Long = 0L,
        /** 允许的实例数；0 表示不限 */
        val instances: Int = 0,
        /** 授权类型，自定义用途 */
        val type: String = "default",
        /** 许可证唯一 id，用于吊销名单比对 */
        val id: String = "",
        /** 签发时间戳（毫秒） */
        val issuedAt: Long = 0L,
        /** 可选：绑定的机器指纹，为空表示不绑定 */
        val machineId: String = "",
    ) {
        /** 是否在有效期内 */
        fun notExpired(now: Long = System.currentTimeMillis()): Boolean =
            expiredAt == 0L || expiredAt >= now

        /** 域名是否匹配；支持 *.example.com 这类通配 */
        fun hostMatches(queryHost: String): Boolean {
            if (host == "*" || host.isEmpty()) return true
            val q = queryHost.trim().lowercase().substringBefore(':')
            val h = host.trim().lowercase()
            if (h == q) return true
            // *.example.com 匹配 a.example.com 和多级子域
            if (h.startsWith("*.")) {
                val base = h.substring(2)
                return q == base || q.endsWith(".$base")
            }
            return false
        }

        /** 机器指纹是否匹配；为空表示不校验 */
        fun machineMatches(queryId: String): Boolean =
            machineId.isEmpty() || machineId == queryId
    }

    // ---------------------------------------------------------------------
    // 密钥
    // ---------------------------------------------------------------------

    /** 生成一对新密钥。只在签发端调用，结果里的私钥绝不能进 jar。 */
    fun generateKeyPair(): KeyPair {
        val gen = KeyPairGenerator.getInstance(ALG)
        return gen.generateKeyPair()
    }

    fun encodePublicKey(key: PublicKey): String =
        Base64.getEncoder().encodeToString(key.encoded)

    fun encodePrivateKey(key: PrivateKey): String =
        Base64.getEncoder().encodeToString(key.encoded)

    fun decodePublicKey(b64: String): PublicKey {
        val bytes = Base64.getDecoder().decode(b64.trim())
        return KeyFactory.getInstance(ALG).generatePublic(X509EncodedKeySpec(bytes))
    }

    fun decodePrivateKey(b64: String): PrivateKey {
        val bytes = Base64.getDecoder().decode(b64.trim())
        return KeyFactory.getInstance(ALG).generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    // ---------------------------------------------------------------------
    // 签发 / 验签
    // ---------------------------------------------------------------------

    /** 把 payload 序列化成紧凑 JSON。字段少，手写比引序列化器可控。 */
    private fun toJson(p: LicensePayload): String {
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        return buildString {
            append('{')
            append("\"host\":").append(q(p.host)).append(',')
            append("\"userMaxLimit\":").append(p.userMaxLimit).append(',')
            append("\"expiredAt\":").append(p.expiredAt).append(',')
            append("\"openApi\":").append(p.openApi).append(',')
            append("\"simpleWebExpiredAt\":").append(p.simpleWebExpiredAt).append(',')
            append("\"instances\":").append(p.instances).append(',')
            append("\"type\":").append(q(p.type)).append(',')
            append("\"id\":").append(q(p.id)).append(',')
            append("\"issuedAt\":").append(p.issuedAt).append(',')
            append("\"machineId\":").append(q(p.machineId))
            append('}')
        }
    }

    /** 从 JSON 还原 payload。只认自己写出去的格式，字段缺失就用默认值。 */
    private fun fromJson(json: String): LicensePayload {
        fun str(key: String): String {
            val m = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)
            return m?.groupValues?.get(1)?.replace("\\\"", "\"")?.replace("\\\\", "\\") ?: ""
        }

        fun num(key: String): Long {
            val m = Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json)
            return m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        }

        fun bool(key: String): Boolean {
            val m = Regex("\"$key\"\\s*:\\s*(true|false)").find(json)
            return m?.groupValues?.get(1)?.toBoolean() ?: false
        }

        return LicensePayload(
            host = str("host").ifEmpty { "*" },
            userMaxLimit = num("userMaxLimit").toInt(),
            expiredAt = num("expiredAt"),
            openApi = bool("openApi"),
            simpleWebExpiredAt = num("simpleWebExpiredAt"),
            instances = num("instances").toInt(),
            type = str("type").ifEmpty { "default" },
            id = str("id"),
            issuedAt = num("issuedAt"),
            machineId = str("machineId"),
        )
    }

    private fun b64u(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun unb64u(s: String): ByteArray =
        Base64.getUrlDecoder().decode(s)

    /**
     * 签发一张许可证
     *
     * @param privateKeyB64 PKCS#8 私钥的 Base64
     */
    fun issue(payload: LicensePayload, privateKeyB64: String): String {
        val body = b64u(toJson(payload).toByteArray(Charsets.UTF_8))
        val sig = Signature.getInstance(ALG).run {
            initSign(decodePrivateKey(privateKeyB64))
            update(body.toByteArray(Charsets.UTF_8))
            sign()
        }
        return body + SEP + b64u(sig)
    }

    /** 验签结果 */
    sealed class VerifyResult {
        /** 通过，带上解析出来的 payload */
        data class Ok(val payload: LicensePayload) : VerifyResult()

        /** 拒绝，reason 是给人看的原因 */
        data class Bad(val reason: String) : VerifyResult()
    }

    /**
     * 校验一张许可证
     *
     * 只做密码学校验，不检查业务条件（域名、过期、机器指纹），
     * 那些由调用方按自己的策略判断——比如某些场景允许过期后只读。
     *
     * @param token         签发的许可证串
     * @param publicKeyB64  X.509 公钥的 Base64
     */
    fun verify(token: String, publicKeyB64: String): VerifyResult {
        if (token.isBlank()) return VerifyResult.Bad("许可证为空")

        val idx = token.lastIndexOf(SEP)
        if (idx <= 0 || idx == token.length - 1) return VerifyResult.Bad("格式不正确")

        val body = token.substring(0, idx)
        val sigB64 = token.substring(idx + 1)

        val payload = try {
            fromJson(String(unb64u(body), Charsets.UTF_8))
        } catch (e: Exception) {
            return VerifyResult.Bad("内容无法解析: ${e.message}")
        }

        val ok = try {
            Signature.getInstance(ALG).run {
                initVerify(decodePublicKey(publicKeyB64))
                update(body.toByteArray(Charsets.UTF_8))
                verify(unb64u(sigB64))
            }
        } catch (e: Exception) {
            return VerifyResult.Bad("验签失败: ${e.message}")
        }

        return if (ok) VerifyResult.Ok(payload) else VerifyResult.Bad("签名不匹配")
    }

    // ---------------------------------------------------------------------
    // 温备份：与旧版对称加密保持兼容，避免老授权立刻失效
    // ---------------------------------------------------------------------

    /**
     * 计算一段内容的 HMAC-SHA256，用作旧格式的等价校验。
     *
     * 说明：旧实现把授权状态交给远端判定，本机不做任何密码学校验，
     * 所以「旧授权继续可用」只能靠保留原来的远程检查路径。
     * 这里提供一个 HMAC 工具，供将来需要本地校验旧票据时使用。
     */
    fun hmacSha256(secret: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return b64u(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }
}
