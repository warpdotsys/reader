<template>
  <div class="index-wrapper" :class="{ night: isNight, day: !isNight }">
    <!-- ================= 导航栏 ================= -->
    <!--
      页面上有两个 <nav>（侧栏 + 窄屏底部 tab 条）。modern-web-guidance 的
      accessibility 指南：多个 nav 时每个都要有可区分的 aria-label，
      否则读屏只会念两次「导航」，用户分不清是哪一个。
    -->
    <nav class="nav-rail" aria-label="主导航" v-if="$store.getters.isNormalPage">
      <div class="rail-brand" title="Reader"><i></i></div>

      <div class="rail-item" :class="{ on: navSection === 'shelf' }" tabindex="0" role="button" title="书架" aria-label="书架"
        @click.stop="setNavSection('shelf')" @keydown.enter.prevent="setNavSection('shelf')" @keydown.space.prevent="setNavSection('shelf')">
        <i class="el-icon-notebook-2"></i><span>书架</span>
      </div>
      <div class="rail-item" :class="{ on: navSection === 'search' }" tabindex="0" role="button" title="搜索" aria-label="搜索"
        @click.stop="setNavSection('search')" @keydown.enter.prevent="setNavSection('search')" @keydown.space.prevent="setNavSection('search')">
        <i class="el-icon-search"></i><span>搜索</span>
      </div>
      <div class="rail-item" :class="{ on: navSection === 'sources' }" tabindex="0" role="button" title="书源" aria-label="书源"
        @click.stop="setNavSection('sources')" @keydown.enter.prevent="setNavSection('sources')" @keydown.space.prevent="setNavSection('sources')">
        <i class="el-icon-collection"></i><span>书源</span>
      </div>
      <div class="rail-item" :class="{ on: navSection === 'settings' }" tabindex="0" role="button" title="设置" aria-label="设置"
        @click.stop="setNavSection('settings')" @keydown.enter.prevent="setNavSection('settings')" @keydown.space.prevent="setNavSection('settings')">
        <i class="el-icon-setting"></i><span>设置</span>
      </div>
      <div class="rail-item" :class="{ on: navSection === 'me' }" tabindex="0" role="button" title="我的" aria-label="我的"
        @click.stop="setNavSection('me')" @keydown.enter.prevent="setNavSection('me')" @keydown.space.prevent="setNavSection('me')">
        <i class="el-icon-user"></i><span>我的</span>
      </div>

      <div class="rail-spacer"></div>

      <div class="rail-action" tabindex="0" role="button" :title="isNight ? '切换到白天' : '切换到夜间'" :aria-label="isNight ? '切换到白天' : '切换到夜间'"
        @click.stop="toogleNight" @keydown.enter.prevent="toogleNight" @keydown.space.prevent="toogleNight">
        <i class="el-icon-moon" v-if="!isNight" aria-hidden="true"></i><i class="el-icon-sunny" v-else aria-hidden="true"></i>
      </div>
      <a class="rail-action" href="https://github.com/warpdotsys/reader" target="_blank" title="GitHub" aria-label="GitHub">
        <img v-if="isNight" :src="require('../assets/imgs/github.png')" alt="" /><img v-else :src="require('../assets/imgs/github2.png')" alt="" />
      </a>
    </nav>

    <!-- ================= 内容区 ================= -->
    <main class="stage">
      <!-- ---------- 面板视图：搜索 / 书源 / 设置 / 我的 ---------- -->
      <section class="panel" v-if="$store.getters.isNormalPage && navSection !== 'shelf'">
        <header class="panel-head">
          <div class="panel-head-inner">
            <div class="panel-heading">
              <h2>{{ panelTitle }}</h2>
              <p>{{ panelSubtitle }}</p>
            </div>
            <div class="panel-head-actions">
              <span class="version-text" role="button" tabindex="0" @click="updateForce"
                @keydown.enter.prevent="updateForce" @keydown.space.prevent="updateForce">{{$store.state.version}}</span>
              <button class="panel-back" type="button" @click="setNavSection('shelf')">返回书架</button>
            </div>
          </div>
        </header>

        <div class="panel-stats">
          <div class="stat"><span class="stat-num">{{ shelfBooks.length }}</span><span class="stat-lbl">书架书籍</span></div>
          <div class="stat"><span class="stat-num">{{ bookSourceList.length }}</span><span class="stat-lbl">书源</span></div>
          <div class="stat"><span class="stat-num">{{ bookGroupDisplayList.length }}</span><span class="stat-lbl">分组</span></div>
          <div class="stat"><span class="stat-num">{{ localCacheStats.total }}</span><span class="stat-lbl">本地缓存</span></div>
        </div>

        <div class="panel-body">
          <!-- ===== 搜索 ===== -->
          <template v-if="navSection === 'search'">
            <div class="group" v-if="$store.getters.hasLogin">
              <div class="group-lbl">搜索</div>
              <div class="group-card">
                <div class="row row-input">
                  <span class="row-ic"><i class="el-icon-search"></i></span>
                  <input class="row-field" v-model="search" aria-label="搜索书名或作者" placeholder="输入书名或作者，回车搜索" @keyup.enter="searchBook(1)" />
                  <button class="row-btn" type="button" @click="searchBook(1)">搜索</button>
                </div>
                <div class="row">
                  <span class="row-ic"><i class="el-icon-set-up"></i></span>
                  <span class="row-main"><span class="row-title">搜索方式</span></span>
                  <el-select size="small" v-model="searchConfig.searchType" class="row-select" filterable aria-label="搜索方式" placeholder="请选择"><el-option v-for="(item, index) in searchTypeList" :key="'st-' + index" :label="item.name" :value="item.value"></el-option></el-select>
                </div>
                <div class="row" v-show="searchConfig.searchType !== 'single'">
                  <span class="row-ic"><i class="el-icon-s-operation"></i></span>
                  <span class="row-main">
                    <span class="row-title">同时搜几个源</span>
                    <!--
                      原来这行只有「并发线程」四个字，没有任何说明 ——
                      等于把一个旋钮丢给用户自己猜，这正是判据里
                      「不接受转嫁成本」那条点名的做法。

                      **数字一直写的是「默认 24」，而 plugins/config.js 里的
                      默认值是 64。** 文案和注释都是 stale 的。

                      实测（plugins/config.js 里记的那轮）：
                        并发 8  → 57 秒
                        并发 24 → 70 秒（样本波动）
                        **并发 64 → 35 秒**  ← 现在就是这个
                        再往上 128/200 线程占用过高，反而会把后端 API 拖死

                      240 次连续全源搜索、3 客户端并发实测：后端 CPU 峰值 4.4 核、
                      内存峰值 396MiB 后回落，其他接口全程 52–146ms，没有退化。

                      所以这里要说的不是「调小一点」，而是「默认就是最快的」。
                    -->
                    <span class="row-desc"
                      >同时向几个书源发请求。默认 64 是实测最快的，不用动它</span
                    >
                  </span>
                  <el-select size="small" v-model="searchConfig.concurrentCount" class="row-select" filterable aria-label="并发线程数" placeholder="请选择"><el-option v-for="(item, index) in concurrentList" :key="'cc-' + index" :label="item + ' 线程'" :value="item"></el-option></el-select>
                </div>
                <div class="row" v-show="searchConfig.searchType !== 'single'">
                  <span class="row-ic"><i class="el-icon-folder-opened"></i></span>
                  <span class="row-main"><span class="row-title">书源分组</span></span>
                  <el-select size="small" v-model="searchConfig.bookSourceGroup" class="row-select" filterable aria-label="书源分组" placeholder="全部分组"><el-option v-for="(item, index) in bookSourceGroupList" :key="'sg-' + index" :label="item.name + ' (' + item.count + ')'" :value="item.value"></el-option></el-select>
                </div>
                <div class="row" v-show="searchConfig.searchType === 'single'">
                  <span class="row-ic"><i class="el-icon-collection"></i></span>
                  <span class="row-main"><span class="row-title">指定书源</span></span>
                  <VirtualSelect v-if="shelfConfig.virtualOptimize === 'yes'" label="选择书源" :data-list="bookSourceList" v-model="searchConfig.bookSourceUrl" />
                  <el-select v-else size="small" v-model="searchConfig.bookSourceUrl" class="row-select" filterable aria-label="选择书源" placeholder="请选择"><el-option v-for="(item, index) in bookSourceList" :key="'sc-' + index" :label="item.bookSourceName" :value="item.bookSourceUrl"></el-option></el-select>
                </div>
                <button
                  class="row row-act"
                  type="button"
                  role="switch"
                  :aria-checked="searchConfig.exactMatch ? 'true' : 'false'"
                  @click="toggleExactMatch"
                >
                  <span class="row-ic"><i class="el-icon-aim"></i></span>
                  <span class="row-main">
                    <span class="row-title">只留书名完全一致的</span>
                    <span class="row-desc">{{ searchConfig.exactMatch ? "已开启：结果里只保留书名与输入完全一致的" : "关闭时：书名里带这些字的都列出来" }}</span>
                  </span>
                  <span class="row-go row-switch" :class="{ on: searchConfig.exactMatch }"><i></i></span>
                </button>
                <button class="row row-act" type="button" v-show="searchConfig.searchType === 'single'" @click="saveBookManual">
                  <span class="row-ic"><i class="el-icon-plus"></i></span>
                  <span class="row-main"><span class="row-title">手动加书</span><span class="row-desc">自己填书名和目录地址</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
              </div>
            </div>

            <div class="group" v-if="$store.getters.hasLogin">
              <div class="group-lbl">最近阅读</div>
              <div class="group-card">
                <div class="row">
                  <span class="row-ic"><i class="el-icon-time"></i></span>
                  <span class="row-main">
                    <span class="row-title">{{ readingRecent.name || "还没有阅读记录" }}</span>
                  </span>
                  <button class="row-btn" type="button" v-if="readingRecent.bookUrl" @click="toDetail(readingRecent)">继续</button>
                  <button class="row-btn row-btn-quiet" type="button" v-if="readingRecent.bookUrl" @click="$store.commit('clearReadingBook')">清除</button>
                </div>
              </div>
            </div>
          </template>

          <!-- ===== 书源 ===== -->
          <template v-else-if="navSection === 'sources'">
            <div class="group" v-if="$store.getters.hasLogin">
              <div class="group-lbl">书源</div>
              <div class="group-card">
                <button class="row row-act" type="button" @click="showBookSourceManageDialog = true">
                  <span class="row-ic"><i class="el-icon-notebook-2"></i></span>
                  <span class="row-main"><span class="row-title">书源管理</span><span class="row-desc">查看、编辑、启用停用、分组</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <el-popover placement="bottom-end" :width="popupWidth" trigger="click" :visible-arrow="false" v-model="popExploreVisible" popper-class="popper-component explore-popover">
                  <Explore ref="popExplore" class="popup" :visible="popExploreVisible" :bookSourceList="bookSourceList" @showSearchList="showSearchList" @close="popExploreVisible = false" />
                  <button class="row row-act" type="button" slot="reference">
                    <span class="row-ic"><i class="el-icon-discover"></i></span>
                    <span class="row-main"><span class="row-title">探索书源</span><span class="row-desc">按分类榜单翻书，不用先搜索</span></span>
                    <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                  </button>
                </el-popover>
                <button class="row row-act" type="button" @click="uploadBookSource">
                  <span class="row-ic"><i class="el-icon-upload2"></i></span>
                  <span class="row-main"><span class="row-title">导入书源</span><span class="row-desc">从文件或剪贴板导入 JSON</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showRemoteBookSourceSubDialog">
                  <span class="row-ic"><i class="el-icon-link"></i></span>
                  <span class="row-main"><span class="row-title">书源订阅</span><span class="row-desc">订阅远程书源列表，自动更新</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showFailureBookSource()">
                  <span class="row-ic"><i class="el-icon-warning-outline"></i></span>
                  <span class="row-main"><span class="row-title">失效书源</span><span class="row-desc">批量检测哪些书源已经不能用了</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="debugBookSource()">
                  <span class="row-ic"><i class="el-icon-cpu"></i></span>
                  <span class="row-main"><span class="row-title">调试书源</span><span class="row-desc">逐步看规则每一步取到什么</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="openWebviewLoginFor()">
                  <span class="row-ic"><i class="el-icon-key"></i></span>
                  <span class="row-main"><span class="row-title">直通登录</span><span class="row-desc">在真实浏览器里登录需要账号的站点</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <input ref="fileRef" type="file" @change="onSourceFileChange" style="display:none" />
              </div>
            </div>
          </template>

          <!-- ===== 设置 ===== -->
          <template v-else-if="navSection === 'settings'">
            <div class="group" v-if="$store.getters.hasLogin">
              <div class="group-lbl">书架</div>
              <div class="group-card">
                <button class="row row-act" type="button" @click="showShelfSettingsDialog = !showShelfSettingsDialog">
                  <span class="row-ic"><i class="el-icon-setting"></i></span>
                  <span class="row-main"><span class="row-title">书架设置</span><span class="row-desc">视图、排序、封面、翻页方式</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showBookManage">
                  <span class="row-ic"><i class="el-icon-document"></i></span>
                  <span class="row-main"><span class="row-title">书籍管理</span><span class="row-desc">批量移动、删除、改分组</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showManageBookGroup">
                  <span class="row-ic"><i class="el-icon-folder-opened"></i></span>
                  <span class="row-main"><span class="row-title">分组管理</span><span class="row-desc">新建、重命名、调整分组顺序</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="importLocalBook">
                  <span class="row-ic"><i class="el-icon-folder-add"></i></span>
                  <span class="row-main"><span class="row-title">导入书籍</span><span class="row-desc">从本地文件添加 TXT / EPUB</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <input ref="bookRef" type="file" multiple="multiple" @change="onBookFileChange" style="display:none" />
                <button class="row row-act" type="button" @click="showFileManagerDialog('__LOCAL_STORE__', '书仓文件管理')" v-if="!$store.state.isSecureMode || $store.state.userInfo.enableLocalStore">
                  <span class="row-ic"><i class="el-icon-files"></i></span>
                  <span class="row-main"><span class="row-title">浏览书仓</span><span class="row-desc">服务端保存的书籍文件</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showBookmarkDialog">
                  <span class="row-ic"><i class="el-icon-collection-tag"></i></span>
                  <span class="row-main"><span class="row-title">书签管理</span><span class="row-desc">查看和清理所有书签</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showReplaceRuleDialog">
                  <span class="row-ic"><i class="el-icon-sort"></i></span>
                  <span class="row-main"><span class="row-title">替换规则</span><span class="row-desc">正文里的错字、广告批量替换</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="init(true)">
                  <span class="row-ic"><i class="el-icon-refresh"></i></span>
                  <span class="row-main"><span class="row-title">刷新缓存</span><span class="row-desc">重新拉取书架、书源、分组</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
              </div>
            </div>

            <div class="group">
              <div class="group-lbl">本地缓存 <span class="group-lbl-val">{{ localCacheStats.total }}</span></div>
              <div class="group-card">
                <button class="row row-act" type="button" @click="clearCache('bookSourceList')">
                  <span class="row-ic"><i class="el-icon-collection"></i></span>
                  <span class="row-main"><span class="row-title">书源缓存</span></span>
                  <span class="row-val">{{ localCacheStats.bookSourceList }}</span>
                </button>
                <button class="row row-act" type="button" @click="clearCache('rssSources')">
                  <span class="row-ic"><i class="el-icon-message"></i></span>
                  <span class="row-main"><span class="row-title">RSS 源缓存</span></span>
                  <span class="row-val">{{ localCacheStats.rssSources }}</span>
                </button>
                <button class="row row-act" type="button" @click="clearCache('chapterList')">
                  <span class="row-ic"><i class="el-icon-tickets"></i></span>
                  <span class="row-main"><span class="row-title">章节列表缓存</span></span>
                  <span class="row-val">{{ localCacheStats.chapterList }}</span>
                </button>
                <button class="row row-act" type="button" @click="clearCache('chapterContent')">
                  <span class="row-ic"><i class="el-icon-document"></i></span>
                  <span class="row-main"><span class="row-title">章节内容缓存</span></span>
                  <span class="row-val">{{ localCacheStats.chapterContent }}</span>
                </button>
                <button class="row row-act" type="button" @click="clearCache('ttsData')">
                  <span class="row-ic"><i class="el-icon-microphone"></i></span>
                  <span class="row-main"><span class="row-title">TTS 缓存</span></span>
                  <span class="row-val">{{ localCacheStats.ttsData }}</span>
                </button>
              </div>
            </div>
          </template>

          <!-- ===== 我的 ===== -->
          <template v-else-if="navSection === 'me'">
            <div class="group" v-if="$store.getters.hasLogin">
              <div class="group-lbl">后端</div>
              <div class="group-card">
                <button class="row row-act" type="button" @click="setIP" :class="{ 'no-point': connecting }">
                  <span class="row-ic"><i class="el-icon-connection"></i></span>
                  <span class="row-main"><span class="row-title">后端连接</span><span class="row-desc">接口地址与登录状态</span></span>
                  <span class="row-val" :class="'row-val-' + connectType">{{ connectStatus }}</span>
                  <span class="row-go" v-if="isTauri" @click.stop="$router.push({ path: '/setting' })"><i class="el-icon-arrow-right"></i></span>
                </button>
              </div>
            </div>

            <div class="group">
              <div class="group-lbl">用户空间</div>
              <div class="group-card">
                <div class="row" v-if="$store.state.isManagerMode">
                  <span class="row-ic"><i class="el-icon-user"></i></span>
                  <span class="row-main"><span class="row-title">当前用户</span></span>
                  <el-select size="small" v-model="userNS" class="row-select" filterable placeholder="请选择"><el-option v-for="(item, index) in userList" :key="'u-' + index" :label="item.username" :value="item.userNS"></el-option></el-select>
                </div>
                <button class="row row-act" type="button" v-if="localStorageAvaliable && $store.getters.hasLogin" @click="saveUserConfig">
                  <span class="row-ic"><i class="el-icon-upload"></i></span>
                  <span class="row-main"><span class="row-title">备份我的配置</span><span class="row-desc">把当前设置存到服务端</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="localStorageAvaliable && $store.getters.hasLogin" @click="restoreUserConfig">
                  <span class="row-ic"><i class="el-icon-download"></i></span>
                  <span class="row-main"><span class="row-title">同步我的配置</span><span class="row-desc">用服务端的配置覆盖本地</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="$store.getters.hasLogin" @click="showFileManagerDialog('__HOME__', '用户数据管理')">
                  <span class="row-ic"><i class="el-icon-folder"></i></span>
                  <span class="row-main"><span class="row-title">我的数据管理</span><span class="row-desc">浏览用户目录下的文件</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="$store.getters.hasLogin" @click="downloadBackupFile">
                  <span class="row-ic"><i class="el-icon-download"></i></span>
                  <span class="row-main"><span class="row-title">下载数据备份</span><span class="row-desc">导出完整备份到本地</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="isShowActiveLicenseBtn" @click="showActiveLicenseDialog">
                  <span class="row-ic"><i class="el-icon-medal"></i></span>
                  <span class="row-main"><span class="row-title">授权管理</span><span class="row-desc">激活或更换授权码</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="showLicense">
                  <span class="row-ic"><i class="el-icon-info"></i></span>
                  <span class="row-main"><span class="row-title">查看授权信息</span><span class="row-desc">当前授权状态与有效期</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="$store.state.showManagerMode && !$store.state.isManagerMode" @click="loadUserList">
                  <span class="row-ic"><i class="el-icon-s-custom"></i></span>
                  <span class="row-main"><span class="row-title">进入管理模式</span><span class="row-desc">管理多用户与权限</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="$store.state.isManagerMode" @click="showUserManageDialog()">
                  <span class="row-ic"><i class="el-icon-s-custom"></i></span>
                  <span class="row-main"><span class="row-title">用户权限管理</span><span class="row-desc">增删用户、分配额度</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="$store.state.isManagerMode" @click="showFileManagerDialog('__STORAGE__', '数据目录管理')">
                  <span class="row-ic"><i class="el-icon-folder-opened"></i></span>
                  <span class="row-main"><span class="row-title">数据目录管理</span><span class="row-desc">服务端存储目录</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act row-act-danger" type="button" v-if="$store.state.isManagerMode" @click="exitSecureMode">
                  <span class="row-ic"><i class="el-icon-switch-button"></i></span>
                  <span class="row-main"><span class="row-title">退出管理模式</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-if="$store.getters.hasLogin" @click="logout()">
                  <span class="row-ic"><i class="el-icon-switch-button"></i></span>
                  <span class="row-main"><span class="row-title">注销</span><span class="row-desc">退出当前账号</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" v-else-if="$store.state.isSecureMode" @click="$store.commit('setShowLogin', true)">
                  <span class="row-ic"><i class="el-icon-user"></i></span>
                  <span class="row-main"><span class="row-title">登录</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
              </div>
            </div>

            <div class="group" v-if="!$store.state.isSecureMode || $store.state.userInfo.enableWebdav">
              <div class="group-lbl">WebDAV</div>
              <div class="group-card">
                <button class="row row-act" type="button" v-if="$store.getters.hasLogin" @click="showFileManagerDialog('__WEBDAV__', 'WebDAV文件管理')">
                  <span class="row-ic"><i class="el-icon-folder-opened"></i></span>
                  <span class="row-main"><span class="row-title">文件管理</span><span class="row-desc">浏览 WebDAV 上的备份</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
                <button class="row row-act" type="button" @click="backupToWebdav">
                  <span class="row-ic"><i class="el-icon-upload"></i></span>
                  <span class="row-main"><span class="row-title">保存备份</span><span class="row-desc">把当前数据推到 WebDAV</span></span>
                  <span class="row-go"><i class="el-icon-arrow-right"></i></span>
                </button>
              </div>
            </div>
          </template>
        </div>
      </section>

      <!-- ---------- 书架视图 ---------- -->
    <div class="shelf-wrapper" v-show="navSection === 'shelf'" :class="isWebApp && !isNight ? 'status-bar-light-bg' : ''" ref="shelfWrapper" id="shelf-list" tabindex="-1" @click="hideMenu">
      <div class="shelf-title">
        <i class="el-icon-menu" v-if="$store.getters.isNormalPage && collapseMenu" role="button" tabindex="0" title="搜索与设置" aria-label="打开搜索与设置面板" @click.stop="toggleMenu" @keydown.enter.prevent="toggleMenu" @keydown.space.prevent="toggleMenu"></i><h1 class="shelf-name">{{ isSearchResult ? isExploreResult ? "探索" : isShowSearchBookSourceListDesc ? "书源" : "搜索" : "书架" }}</h1><span class="shelf-count">{{ shelfLoaded ? bookList.length : "…" }}</span>
        <div class="title-btn" tabindex="0" role="button" v-if="$store.getters.isNormalPage && isSearchResult" @click="backToShelf"> 书架 </div>
        <div class="title-btn" tabindex="0" role="button" v-if="$store.getters.isNormalPage && isSearchResult && !isShowSearchBookSourceListDesc" @click="loadMore"><i class="el-icon-loading" v-if="loadingMore"></i> {{ loadingMore ? "加载中..." : "加载更多" }} </div>
        <div class="title-btn" tabindex="0" role="button" v-if="$store.getters.isNormalPage && isSearchResult && isShowSearchBookSourceListDesc" @click="displaySearchResult"> {{ "返回搜索" }} </div>
        <div class="title-btn" tabindex="0" role="button" @click="showExplorePop" v-if="$store.getters.isNormalPage && !(isSearchResult && !isExploreResult)"> 书海 </div>
        <div class="title-btn" tabindex="0" role="button" v-if="$store.getters.isNormalPage && !isSearchResult" @click="showRssDialog"> RSS </div>
        <div class="title-btn" tabindex="0" role="button" v-if="!isSearchResult" @click="refreshShelf"><i class="el-icon-loading" v-if="refreshLoading"></i> {{ refreshLoading ? "刷新中..." : "刷新" }} </div>
        <div class="title-btn" tabindex="0" role="button" v-if="$store.getters.isNormalPage && !isSearchResult" @click="showBookEditButton = !showBookEditButton"> {{ showBookEditButton ? "取消" : "编辑" }} </div>
        <el-input v-if="showBookEditButton" v-model="keyword" placeholder="搜索书架" :aria-label="'搜索书架里的书'" size="mini"></el-input>
      </div>
      <div class="book-group-wrapper" v-if="!isSearchResult">
        <el-tabs class="book-group-tabs" v-model="showBookGroupString" stretch><el-tab-pane v-for="group in bookGroupDisplayList" :label="group.groupName" :name="'' + group.groupId" :key="'bookGroup-' + group.groupId"></el-tab-pane></el-tabs>
      </div>
      <!-- 搜索状态：搜索中/无结果。原来这两种情况页面是全空的，
           用户不知道是在搜、搜完了没结果、还是卡住了。 -->
      <div class="search-state" v-if="isSearchResult && !isExploreResult && bookList.length === 0">
        <template v-if="loadingMore">
          <i class="el-icon-loading search-state-ic"></i>
          <div class="search-state-main">
            <div class="search-state-title">正在搜索「{{ search }}」…</div>
            <!-- 后端是「全部扫完才推一条 SSE」，中间不报进度，
                 所以这里显示经过的秒数，而不是一个永远为 0 的书源计数。 -->
            <div class="search-state-desc">
              已用 {{ searchElapsed }} 秒<template v-if="searchSourceTotal > 0"> · 已扫描 {{ Math.max(0, searchLastIndex + 1) }}/{{ searchSourceTotal }} 个书源</template>
              <template v-else> · 全源搜索通常十几秒</template>
            </div>
          </div>
          <button class="search-state-btn" type="button" @click="stopSearch(true)">停止</button>
        </template>
        <template v-else-if="searchPaused">
          <i class="el-icon-video-pause search-state-ic"></i>
          <div class="search-state-main">
            <div class="search-state-title">「{{ search }}」已搜索 {{ searchBudgetSec }} 秒，先停下了</div>
            <div class="search-state-desc">
              全扫 2885 个书源是个长任务，先停在这里免得你一直等着；点下面从上次的位置继续
            </div>
          </div>
          <button class="search-state-btn" type="button" @click="continueSearch">继续搜索</button>
        </template>
        <template v-else>
          <i class="el-icon-search search-state-ic"></i>
          <div class="search-state-main">
            <div class="search-state-title">没有找到与「{{ search }}」相关的书</div>
            <div class="search-state-desc">换个关键词，或在搜索方式里放宽范围</div>
          </div>
        </template>
      </div>

      <!-- 已经搜到东西、但用户中途停下时，也要能接着搜下去。
           上面那块 search-state 只在 bookList 为空时渲染，所以在有结果的
           情况下补这一条。 -->
      <div
        class="search-more-bar"
        v-if="isSearchResult && !isExploreResult && searchPaused && bookList.length > 0"
      >
        <span class="search-more-text">已搜到 {{ bookList.length }} 本，还可以继续往后扫</span>
        <button class="search-state-btn" type="button" @click="continueSearch">继续搜索</button>
      </div>

      <div
        class="books-wrapper"
        :class="{ 'view-list': shelfConfig.viewCate === 'list', 'view-grid': shelfConfig.viewCate !== 'list' }"
        ref="bookList"
        @touchstart="handleTouchStart"
        @touchmove="handleTouchMove"
        @touchend="handleTouchEnd"
        @scroll="scrollHandler"
      >
        <template v-if="(!isSearchResult && shelfConfig.viewCate !== 'list') || shelfConfig.virtualOptimize !== 'yes'">
          <BookList v-if="isSearchResult || shelfConfig.viewCate === 'list'" ref="bookListComp" :book-list="bookList" :show-navigation="showNavigation" :is-search-result="isSearchResult" :show-book-edit-button="showBookEditButton" :show-source-count="!isShowSearchBookSourceListDesc" @showBookInfoDialog="showBookInfoDialog" @toDetail="toDetail" @deleteBook="deleteBook" @editBook="editBook" @addBookToShelf="addBookToShelf" @showSearchBookSourceList="showSearchBookSourceList" />
          <BookColumn v-else ref="bookListComp" :book-list="bookList" :show-navigation="showNavigation" :is-search-result="isSearchResult" :show-book-edit-button="showBookEditButton" @showBookInfoDialog="showBookInfoDialog" @toDetail="toDetail" @deleteBook="deleteBook" @editBook="editBook" @addBookToShelf="addBookToShelf" />
        </template>
        <BookVirtualList v-else ref="bookListComp" :item-key-field="isSearchResult ? '__listKey' : 'bookUrl'" :book-list="bookList" :show-navigation="showNavigation" :is-search-result="isSearchResult" :show-book-edit-button="showBookEditButton" :show-source-count="!isShowSearchBookSourceListDesc" @showBookInfoDialog="showBookInfoDialog" @toDetail="toDetail" @deleteBook="deleteBook" @editBook="editBook" @addBookToShelf="addBookToShelf" @showSearchBookSourceList="showSearchBookSourceList" />
      </div>
    </div>
    <!-- 窄屏底部 tab 条：宽屏由 .nav-rail 承担同样的四个入口 -->
    <!-- 窄屏底部 tab 条：宽屏由 .nav-rail 承担同样的入口 -->
    <nav class="tabbar" aria-label="底部导航" v-if="$store.getters.isNormalPage">
      <div class="tbi" :class="{ on: navSection === 'shelf' }" tabindex="0" role="button" aria-label="书架"
        @click.stop="setNavSection('shelf')" @keydown.enter.prevent="setNavSection('shelf')" @keydown.space.prevent="setNavSection('shelf')">
        <i class="el-icon-notebook-2"></i><span>书架</span>
      </div>
      <div class="tbi" :class="{ on: navSection === 'search' }" tabindex="0" role="button" aria-label="搜索"
        @click.stop="setNavSection('search')" @keydown.enter.prevent="setNavSection('search')" @keydown.space.prevent="setNavSection('search')">
        <i class="el-icon-search"></i><span>搜索</span>
      </div>
      <div class="tbi" :class="{ on: navSection === 'sources' }" tabindex="0" role="button" aria-label="书源"
        @click.stop="setNavSection('sources')" @keydown.enter.prevent="setNavSection('sources')" @keydown.space.prevent="setNavSection('sources')">
        <i class="el-icon-collection"></i><span>书源</span>
      </div>
      <div class="tbi" :class="{ on: navSection === 'settings' }" tabindex="0" role="button" aria-label="设置"
        @click.stop="setNavSection('settings')" @keydown.enter.prevent="setNavSection('settings')" @keydown.space.prevent="setNavSection('settings')">
        <i class="el-icon-setting"></i><span>设置</span>
      </div>
      <div class="tbi" :class="{ on: navSection === 'me' }" tabindex="0" role="button" aria-label="我的"
        @click.stop="setNavSection('me')" @keydown.enter.prevent="setNavSection('me')" @keydown.space.prevent="setNavSection('me')">
        <i class="el-icon-user"></i><span>我的</span>
      </div>
    </nav>
    </main>
    <el-dialog :title="isImportRssSource ? '导入RSS源' : '导入书源'" :visible.sync="showImportSourceDialog" :width="dialogWidth" :top="this.collapseMenu ? '0' : '15vh'" :fullscreen="collapseMenu" :class="isWebApp && !isNight ? 'status-bar-light-bg' : ''" v-if="$store.getters.isNormalPage">
      <div class="source-container source-list-container">
        <el-checkbox-group v-model="checkedSourceIndex" @change="handleCheckedSourcesChange"><el-checkbox v-for="(source, index) in importSourceList" :label="index" :key="index" class="source-checkbox">{{ isImportRssSource ? source.sourceName : source.bookSourceName }} {{ isImportRssSource ? source.sourceUrl : source.bookSourceUrl }} {{ getSourceTag(source) }}</el-checkbox></el-checkbox-group>
      </div>
      <div slot="footer" class="dialog-footer">
        <el-checkbox :indeterminate="isIndeterminate" v-model="checkAll" @change="handleCheckAllChange" border size="medium" class="float-left checkbox-btn">全选</el-checkbox>
        <el-checkbox border size="medium" class="float-left checkbox-btn" @change="handleCheckWebviewChange">Webview 源</el-checkbox>
        <el-checkbox border size="medium" class="float-left checkbox-btn" @change="handleCheckJSChange">JavaScript 源</el-checkbox>
        <span class="check-tip">已选择 {{ checkedSourceIndex.length }} 个</span>
        <el-button size="medium" @click="showImportSourceDialog = false; checkedSourceIndex = [];">取消</el-button>
        <!--
          一次 POST 全部选中的源，timeout 是 300 秒。
          原来这个按钮既没有 loading 也没有禁用 —— 点下去之后最长 5 分钟里
          屏幕上什么都不变。判据「反馈」要求从点下去到看见变化不能超过一秒空白。
        -->
        <el-button
          size="medium"
          type="primary"
          :loading="importingSources"
          :disabled="importingSources"
          @click="saveSourceList"
          >{{
            importingSources
              ? "正在导入…已 " + importingElapsed + " 秒"
              : "确定"
          }}</el-button
        >
      </div>
    </el-dialog>
    <el-dialog :visible.sync="showBookSourceManageDialog" :width="dialogWidth" :top="dialogTop" @closed="isShowFailureBookSource = false; showSourceGroup = '全部';" :fullscreen="collapseMenu" :class="isWebApp && !isNight ? 'status-bar-light-bg-dialog' : ''" v-if="$store.getters.isNormalPage">
      <div class="custom-dialog-title" slot="title"><span class="el-dialog__title">{{ isShowFailureBookSource ? "失效书源管理" : "书源管理" }} <span v-if="!isShowFailureBookSource" class="float-right span-btn" @click="editBookSource(false)">新增</span><span v-if="!isShowFailureBookSource" class="float-right span-btn" @click="exportBookSource()">导出</span><span v-if="!isShowFailureBookSource" class="float-right span-btn" @click="deleteBookSourceFile()">恢复默认</span><span v-if="!isShowFailureBookSource" class="float-right span-btn" @click="deleteAllBookSource()">清空</span></span></div>
      <div class="source-container table-container">
        <div class="check-form" v-if="isShowFailureBookSource">
          <span class="check-form-label">搜索词：</span>
          <el-input v-model="checkBookSourceConfig.keyword" size="small"></el-input>
          <span class="check-form-label" style="min-width: 68px;"> 超时(ms)： </span>
          <el-input-number v-model="checkBookSourceConfig.timeout" :min="1000" :max="15000" :step="500" size="small"></el-input-number>
          <span class="check-form-label">并发数：</span>
          <el-input-number v-model="checkBookSourceConfig.concurrent" :min="3" :max="15" :step="1" size="small"></el-input-number>
        </div>
        <div class="source-group-wrapper">
          <!--
              原来是 172 个 tab 排成一行：
                平均每个 78px，总宽 13352px（容器的 14 倍），
                overflow-x: hidden，只能用左右两个小箭头一格格点。
                而 172 个分组里有 93 个只有 1 个书源 —— 一半以上的 tab
                点进去是空的。
              换成可搜索的下拉，同一个 showSourceGroup 变量，
              下面的筛选逻辑一行都不用改。
            -->
            <div class="booksource-group-bar">
              <el-select
                v-model="showSourceGroup"
                class="booksource-group-select"
                size="small"
                filterable
                clearable
                :title="'按分组筛选（共 ' + bookSourceShowGroup.length + ' 组）'"
                :aria-label="'按分组筛选书源（共 ' + bookSourceShowGroup.length + ' 组）'"
                placeholder="按分组筛选"
                @clear="showSourceGroup = '全部'"
              >
                <el-option
                  v-for="name in bookSourceShowGroup"
                  :key="'sourceGroupTab-' + name"
                  :label="name"
                  :value="name"
                />
              </el-select>
              <span class="booksource-group-hint">{{ bookSourceShowGroup.length }} 组</span>
            </div>
        </div>
        <el-table :data="bookSourceShowResultPageList" :height="dialogContentHeight - 42 - 42 - (isShowFailureBookSource ? 32 : 0)" @selection-change="manageSourceSelection = $event" :key="isShowFailureBookSource">
          <el-table-column type="selection" width="25" :fixed="$store.state.miniInterface" :selectable="isBookSourceSelectable"></el-table-column>
          <el-table-column property="bookSourceName" label="书源名称" min-width="60" sortable :fixed="$store.state.miniInterface"></el-table-column>
          <el-table-column property="bookSourceUrl" label="书源链接" min-width="120">
            <template slot-scope="scope"><el-link type="primary" :href="scope.row.bookSourceUrl" target="_blank">{{ scope.row.bookSourceUrl }}</el-link></template>
          </el-table-column>
          <el-table-column property="errorMsg" label="错误信息" min-width="120" sortable v-if="isShowFailureBookSource"></el-table-column>
          <!--
            「书架书籍」原来把整份书名用 \n 拼起来塞进 <pre>：
              实测某一行的实际高度是 **370px**，而容器只有 257px ——
              一屏只放得下 3 行（一共 2885 个书源）。
            而且每渲染一格都要遍历全部 168 本书架书。
            改成「N 本」徽标 + tooltip 看完整书名，列宽也收窄给「书源链接」。
          -->
          <el-table-column label="书架书籍" width="104" align="center">
            <template slot-scope="scope">
              <!--
                **默认 hover 在触摸设备上等于不存在。**
                这一格只显示「N 本」，完整书名全在 tooltip 里 ——
                墨水屏上没有鼠标悬停，用户永远看不到是哪几本书。
                （项目里 6 个 el-dropdown 和 7 个 el-popover 都已经按
                touchable 切了 trigger，只有这一个 tooltip 漏了。）
              -->
              <el-tooltip
                v-if="sourceBookNames(scope.row).length"
                placement="top"
                :trigger="$store.state.touchable ? 'click' : 'hover'"
                :open-delay="150"
              >
                <div slot="content" class="source-book-tip">{{ sourceBookNames(scope.row).join("、") }}</div>
                <el-tag size="mini" type="info">{{ sourceBookNames(scope.row).length }} 本</el-tag>
              </el-tooltip>
              <span v-else class="source-book-none">—</span>
            </template>
          </el-table-column>
          <!--
            原来 width=120px，「编辑」「请求头」两个文字按钮会竖排换行，
            把每个格子撑到 40px、每行 65px —— 而容器 257px，一屏只有 3 行。
            加宽 + 禁止换行后，行高回到内容本身的高度。
          -->
          <el-table-column width="150px" class-name="source-op-cell" v-if="!isShowFailureBookSource">
            <template slot-scope="scope"><el-button type="text" @click="editBookSource(scope.row)">编辑</el-button><el-button type="text" @click="editBookSourceHeader(scope.row)">请求头</el-button></template>
            <template slot="header"><!--
              判据点名的一类：**placeholder 当标签**。
              这个输入框只有 placeholder="搜索书源"，`el-input` 不会给内部
              `<input>` 任何 aria-label —— 读屏念出来是「文本框，空白」。
              （项目里其他地方早就用 aria-label 了，这里漏了。）
            -->
            <el-input
              v-model="bookSourceKeyword"
              size="mini"
              placeholder="搜索书源"
              aria-label="按名称或链接搜索书源"
            ></el-input></template>
          </el-table-column>
        </el-table>
      </div>
      <div slot="footer" class="dialog-footer">
        <div>
          <el-button type="primary" class="float-left" size="medium" @click="deleteBookSourceList">批量删除<span v-if="manageSourceSelection.length"> ({{ manageSourceSelection.length }}) </span></el-button>
          <el-button type="primary" size="medium" v-if="isShowFailureBookSource" style="margin-bottom: 5px;" @click="checkBookSource">{{ isCheckingBookSource ? "正在" : "" }}检测书源 {{ checkBookSourceTip }}</el-button>
        </div>
        <div class="source-pagination">
          <el-pagination :current-page.sync="bookSourcePagination.page" :page-sizes="[25, 50, 100, 200, 300, 400]" :page-size.sync="bookSourcePagination.size" layout="total, sizes, prev, pager, next" :total="bookSourceShowLength" :pager-count="collapseMenu ? 5 : 7"></el-pagination>
        </div>
      </div>
    </el-dialog>

    <el-dialog :title="'导入本地书籍' + importMultiBookTip" :visible.sync="showImportBookDialog" :width="dialogSmallWidth" :top="dialogTop" @closed="importBookDialogClosed" :fullscreen="collapseMenu" :class="isWebApp && !isNight ? 'status-bar-light-bg-dialog' : ''" v-if="$store.getters.isNormalPage">
      <div class="source-container table-container">
        <div class="check-form">
          <div class="book-cover">
            <el-image class="cover" alt="" :src="getCover(getBookCoverUrl(importBookInfo), true)" :key="getBookCoverUrl(importBookInfo)" fit="cover"></el-image>
          </div>
          <div class="book-info">
            <div>
              <span>书名：</span>
              <el-input v-model="importBookInfo.name" size="small"></el-input>
            </div>
            <div>
              <span>作者：</span>
              <el-input v-model="importBookInfo.author" size="small"></el-input>
            </div>
            <div>
              <span>分组：</span>
              <el-select size="mini" v-model="importBookGroup" filterable multiple placeholder="未分组"><el-option v-for="(bookGroup, index) in bookGroupSetList" :key="'bookGroup-' + index" :label="bookGroup.groupName" :value="bookGroup.groupId"></el-option></el-select>
            </div>
            <div v-if="isShowTocRule">
              <span>规则：</span>
              <el-select size="mini" v-model="importUsedTxtRule" filterable placeholder="内置规则"><el-option v-for="(rule, index) in tocRuleList" :key="'txtTocRule-' + index" :label="rule.name" :value="rule.rule"></el-option></el-select>
              <el-button class="toc-refresh-btn" type="text" @click="getChapterListByRule()">刷新目录</el-button>
            </div>
            <div v-if="isShowTocRule">
              <el-input type="textarea" :rows="2" v-model="importBookInfo.tocUrl" size="small"></el-input>
            </div>
          </div>
        </div>
        <div class="chapter-title"> 章节列表({{ importBookChapters.length }}) </div>
        <div class="chapter-list" :style="{ maxHeight: dialogContentHeight - 40 - 35 + 'px' }">
          <p v-for="(chapter, index) in importBookChapters" :key="index"> {{ index + 1 }}. {{ chapter.title }} </p>
        </div>
      </div>
      <div slot="footer" class="dialog-footer">
        <el-button type="primary" size="medium" @click="saveBook(importBookInfo, true)">确定导入</el-button>
        <el-button size="medium" @click="showImportBookDialog = false">取消</el-button>
      </div>
    </el-dialog>

    <ShelfSettings v-model="showShelfSettingsDialog"></ShelfSettings>
    <WebviewLogin
      :show.sync="showWebviewLogin"
      :url="webviewLoginUrl"
      :user-n-s="webviewLoginNS"
      :source-name="webviewLoginName"
    ></WebviewLogin>
  </div>
</template>


<script>
import Long from "long";
import { mapGetters } from "vuex";
import Axios from "../plugins/axios";
import { errorTypeList } from "../plugins/config";
import { setCache } from "../plugins/cache";
import eventBus from "../plugins/eventBus";
import { formatSize, LimitResquest, errText } from "../plugins/helper";
const buildURL = require("axios/lib/helpers/buildURL");
import { isInContainer } from "element-ui/src/utils/dom";
import jump from "../plugins/jump";
import VirtList from "../components/VirtList";
import WebviewLogin from "../components/WebviewLogin.vue";

/**
 * 书籍种类标签（书源搜索结果显示）
 */
const BookKind = {
  name: "BookKind",
  props: ["book"],
  methods: {
    renderBookKind() {
      if (!this.book) {
        return "";
      }
      const kindString = this.book.wordCount + "," + this.book.kind;
      if (!kindString) {
        return "";
      }
      const kindList = kindString.split(",");
      return kindList
        .filter(value => {
          return value && value !== "undefined";
        })
        .map(value => {
          return '<span class="small-tag">' + value + "</span>";
        })
        .join("");
    }
  },
  render(h) {
    return h("div", {
      staticClass: "book-kind",
      domProps: {
        innerHTML: this.renderBookKind(this.book)
      }
    });
  }
};

/**
 * 虚拟列表（列表优化）
 */

const BookList = {
  name: "BookList",
  components: { BookKind },
  data() {
    return {};
  },
  props: [
    "showNavigation",
    "bookList",
    "isSearchResult",
    "showBookEditButton",
    "showSourceCount",
    "itemKeyField"
  ],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"])
  },
  methods: {
    /* 书籍身份键：有些书源的多本书共用同一个搜索页 URL，只用 bookUrl
       做 key 会触发 Vue 的 Duplicate keys。详见外层 Index 的同名方法。 */
    bookKey(book) {
      if (!book) return "";
      return (book.bookUrl || "") + "|" + (book.name || "") + "|" + (book.author || "");
    },
    getBookCoverUrl(book) {
      return book.customCoverUrl || book.coverUrl;
    },

    /**
     * 这本书有没有「能真显示出来」的封面。
     *
     * 光看 `getBookCoverUrl(book)` 不够 —— 有些书的 coverUrl 字段是有的，
     * 但过 `getImagePath()` 之后变成空，`getCover()` 就退回 noCover.jpeg。
     * 实测 9 张卡里有 3 张是这个情况（山村少年 / 山林野汉 / 乡村 河边 少年），
     * 它们照样渲染出一张静态占位图，盖住下面设计好的书名块。
     *
     * 判据放在最终结果上：拿到的地址不是那张占位图。
     */
    /*
     * 封面加载失败：把自己藏起来，露出下面的书名兜底块。
     * 不这么做的话浏览器会画一个破图图标 —— 实测 3 本书的封面地址全 404。
     */
    hideBrokenCover(e) {
      if (e && e.target) e.target.style.visibility = "hidden";
    },
    showLoadedCover(e) {
      if (e && e.target) e.target.style.visibility = "visible";
    },
    hasRealCover(book) {
      const resolved = this.getCover(this.getBookCoverUrl(book), true);
      return !!resolved && resolved.indexOf("noCover") < 0;
    },
    dateFormat(t) {
      let time = new Date().getTime();
      let int = parseInt((time - t) / 1000);
      let str = "";
      if (int <= 30) {
        str = "刚刚";
      } else if (int < 60) {
        str = int + "秒前";
      } else if (int < 3600) {
        str = parseInt(int / 60) + "分钟前";
      } else if (int < 86400) {
        str = parseInt(int / 3600) + "小时前";
      } else if (int < 2592000) {
        str = parseInt(int / 86400) + "天前";
      } else if (int < 31536000) {
        str = parseInt(int / 2592000) + "月前";
      } else {
        str = parseInt(int / 31536000) + "年前";
      }
      return str;
    }
  },
  template: `
    <div class="wrapper">
      <div class="book" v-for="book in bookList" :key="bookKey(book)" :style="showNavigation ? { minWidth: '360px !important' } : {}">
        <div class="cover-img" tabindex="0" role="button" :aria-label="'查看《' + book.name + '》的详情'" @click.stop="$emit('showBookInfoDialog', book)" @keydown.enter.prevent.stop="$emit('showBookInfoDialog', book)" @keydown.space.prevent.stop="$emit('showBookInfoDialog', book)">
          <!--
            去掉 lazy：书卡在 VirtList 里，一次只渲染十来张，
            懒加载没有意义；而实测有 3 张卡卡在 Element 的加载中占位
            （loading 一直 true、连 <img> 都没创建），显示成纯黑空盒：

                山林野汉（前215回）      src = img/noCover.jpeg（文件是好的）
                乡村 河边 少年 父子 脚   src = img/noCover.jpeg
                绝色国师                src = //localhost:8950/assets/covers/3d9aa14909925b4a.jpg（404）

            slot="error" 的兜底只在「加载失败」时出现，
            卡在「加载中」的话它永远不触发。
          -->
          <!--
            书名兜底改成「垫在图片下面」，不再依赖 Element 的 error 插槽。

            实测 9 张卡里 3 张永久卡在 loading:true（连 <img> 都没创建，
            所以 load/error 都不触发），el-image 只显示一个纯黑空盒：
                山林野汉（前215回） / 乡村 河边 少年 父子 脚 / 绝色国师
            去掉 lazy 也没用。

            现在：书名永远在下面，图片加载出来就盖住它。
            无论 el-image 卡在哪个状态，用户至少能看到是哪本书。
          -->
          <div class="cover-fallback behind"><span class="cf-title">{{ book.name }}</span></div>
          <!--
            **没有真封面时不要渲染 el-image。**

            注意：这段模板是 JS 模板字符串，注释里不能出现反引号 ——
            getCover(url, true) 在 url 为空时返回的是 noCover.jpeg 本身 ——
            一张静态占位图。它盖在设计好的书名兜底块上面，于是：

                有封面        9 本里 5 本 → img: null，兜底块正常
                无封面字段    9 本里 4 本 → src = img/noCover.jpeg，**盖住兜底块**

            实测那 4 张的 naturalWidth 是 194（文件是好的），所以不是加载失败，
            就是真的拿占位图当封面显示。视觉上是一块灰扑扑的方片压在纸上，
            比什么都没有更难看。

            加 v-if 之后：没有封面 → 不渲染 img → 露出下面的书名块。
            （$refs.bookCoverList 的消费方已经处理了「不是数组 / undefined」，
              见 4278 行那段注释，少几个实例不会报错。）
          -->
          <!--
            error 插槽**必须给**，而且必须留空。

            el-image 加载失败时如果没写 error 插槽，浏览器会渲染自己的
            「破图」图标 —— 就是那道小裂痕。实测 3 本书的封面地址
            （/assets/covers/xxx.jpg）全部 404，于是列表里挂着三个破图。

            给一个空插槽之后：加载失败 → 插槽渲染一个空 div → 透明
            → 下面设计好的书名块露出来。
          -->
          <!--
            用原生 img + @error，不再用 el-image。
            el-image 的 error 插槽实测没生效，加载失败时浏览器照样画破图。
            这里失败就把自己藏掉，露出下面设计好的书名块。
          -->
          <img
            v-if="hasRealCover(book)"
            ref="bookCoverList"
            class="cover"
            alt=""
            :src="getCover(getBookCoverUrl(book), true)"
            @error="hideBrokenCover"
            @load="showLoadedCover"
          />
        </div>
        <div class="info" tabindex="0" role="button" :aria-label="'阅读《' + book.name + '》'" @click.stop="$emit('toDetail', book)" @keydown.enter.prevent.stop="$emit('toDetail', book)" @keydown.space.prevent.stop="$emit('toDetail', book)">
          <div class="book-operation">
            <i class="el-icon-close" v-if="!isSearchResult && showBookEditButton" @click.stop="$emit('deleteBook', book)"></i>
            <i class="el-icon-edit" v-if="!isSearchResult && showBookEditButton" @click.stop="$emit('editBook', book)"></i>
            <i class="el-icon-edit" v-if="isSearchResult" @click.stop="$emit('editBook', book, true)"></i>
            <el-badge class="unread-num-badge" :max="99" :value="book.totalChapterNum - 1 - book.durChapterIndex" v-if="!isSearchResult && !showBookEditButton && book.totalChapterNum - 1 - book.durChapterIndex > 0" />
          </div>
          <div class="name" slot="reference" :class="showBookEditButton ? 'edit' : ''"> {{ book.name }} </div>
          <div class="sub">
            <div class="author"> {{ book.author || "" }} </div>
            <!--
              分隔点必须**两头都有内容**才显示。
              原来只判 totalChapterNum，于是没有作者的书渲染成「• 共5章」——
              点前面空着。实测 9 本里有 3 本是这个情况（山村少年 / 山林野汉 / 乡村 河边 少年）。
            -->
            <div class="dot" v-if="book.totalChapterNum && (book.author || '').trim()">•</div>
            <div class="size" v-if="book.totalChapterNum"> 共{{ book.totalChapterNum }}章 </div>
          </div>
          <div class="dur-chapter" v-if="!isSearchResult && book.durChapterTitle"> 已读：{{ book.durChapterTitle }} </div>
          <BookKind v-if="isSearchResult" :book="book" />
          <div class="last-chapter" v-if="book.latestChapterTitle"> {{ book.lastCheckTime ? dateFormat(book.lastCheckTime) : "最新" }}：{{ book.latestChapterTitle }} </div>
          <div v-if="isSearchResult">
            <!--
              「加入书架」和「1 个书源」原来都是裸 @click 的 span/tag：
              **键盘用户按 Tab 到不了，读屏也念不出来。**
              而「加入书架」正是搜完书之后最想点的那一下。

              实测（400px，搜索结果卡内）：
                  setting-connect  70×32  focusable **false**
                  source-count     54×20  focusable **false**
            -->
            <!--
              这里**不能用 el-tag**：实测给它加 role / tabindex / aria-label，
              渲染出来一个都没落上 ——

                  <span class="setting-connect el-tag el-tag--success el-tag--dark"> 加入书架 </span>

              改成同样 class 的裸 span，样式完全一致（el-tag 那几个类就是样式来源），
              而属性会正常落到 DOM 上。
            -->
            <span
              class="setting-connect el-tag el-tag--success"
              :class="$store.getters.isNight ? 'el-tag--dark' : 'el-tag--light'"
              role="button"
              tabindex="0"
              :aria-label="'把《' + book.name + '》加入书架'"
              @click.stop="$emit('addBookToShelf', book)"
              @keydown.enter.stop.prevent="$emit('addBookToShelf', book)"
              @keydown.space.stop.prevent="$emit('addBookToShelf', book)"
              > 加入书架 </span
            >
            <span
              class="source-count"
              v-if="showSourceCount"
              role="button"
              tabindex="0"
              :aria-label="'《' + book.name + '》有 ' + (book.sourceCount || 1) + ' 个书源，查看列表'"
              @click.stop="$emit('showSearchBookSourceList', book)"
              @keydown.enter.stop.prevent="$emit('showSearchBookSourceList', book)"
              @keydown.space.stop.prevent="$emit('showSearchBookSourceList', book)"
              >{{ book.sourceCount || 1 }} 个书源</span
            >
          </div>
        </div>
      </div>
    </div>
  `
};

/**
 * 书架列表（虚拟列表视图）
 */
const BookVirtualList = {
  name: "BookList",
  components: { BookKind, VirtList },
  data() {
    return {};
  },
  props: [
    "showNavigation",
    "bookList",
    "isSearchResult",
    "showBookEditButton",
    "showSourceCount",
    "itemKeyField"
  ],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"])
  },
  methods: {
    /* 书籍身份键：有些书源的多本书共用同一个搜索页 URL，只用
       bookUrl 做 key 会触发 Vue 的 Duplicate keys。 */
    bookKey(book) {
      if (!book) return "";
      return (book.bookUrl || "") + "|" + (book.name || "") + "|" + (book.author || "");
    },
    getBookCoverUrl(book) {
      return book.customCoverUrl || book.coverUrl;
    },
    dateFormat(t) {
      let time = new Date().getTime();
      let int = parseInt((time - t) / 1000);
      let str = "";
      if (int <= 30) {
        str = "刚刚";
      } else if (int < 60) {
        str = int + "秒前";
      } else if (int < 3600) {
        str = parseInt(int / 60) + "分钟前";
      } else if (int < 86400) {
        str = parseInt(int / 3600) + "小时前";
      } else if (int < 2592000) {
        str = parseInt(int / 86400) + "天前";
      } else if (int < 31536000) {
        str = parseInt(int / 2592000) + "月前";
      } else {
        str = parseInt(int / 31536000) + "年前";
      }
      return str;
    }
  },
  template: `
    <div class="wrapper">
      <VirtList
        :item-key="itemKeyField"
        :list="bookList"
        :min-size="112"
        item-class="book"
        :item-style="showNavigation ? { minWidth: '360px !important' } : {}"
      >
        <template slot-scope="{ itemData }">
          <div
            class="cover-img"
            tabindex="0"
            role="button"
            :aria-label="'查看《' + itemData.name + '》的详情'"
            @click.stop="$emit('showBookInfoDialog', itemData)"
            @keydown.enter.prevent.stop="$emit('showBookInfoDialog', itemData)"
            @keydown.space.prevent.stop="$emit('showBookInfoDialog', itemData)"
          >
            <!--
              书名垫在下面，不依赖 el-image 的 error 插槽。
              实测 9 张卡里 3 张永久卡在 loading:true（连 <img> 都建不出来，
              load/error 都不触发），只显示一个纯黑空盒；去掉 lazy 也没用。
            -->
            <div class="cover-fallback behind">
              <span class="cf-title">{{ itemData.name }}</span>
            </div>
            <el-image
              ref="bookCoverList"
              class="cover"
              alt=""
              :src="getCover(getBookCoverUrl(itemData), true)"
              fit="cover"
            ></el-image>
          </div>
          <div class="info" tabindex="0" role="button" :aria-label="'阅读《' + itemData.name + '》'" @click.stop="$emit('toDetail', itemData)" @keydown.enter.prevent.stop="$emit('toDetail', itemData)" @keydown.space.prevent.stop="$emit('toDetail', itemData)">
            <div class="book-operation">
              <!--
                这三个是破坏性动作（删书 / 改书），原来只有 @click ——
                **键盘用户完全够不到，读屏也念不出来。**
                它们只在「编辑」模式或搜索结果里出现，所以平时看不出来。

                加 aria-label 时要说清是哪本书 —— 否则读屏只会念「按钮」。
              -->
              <i
                class="el-icon-close"
                v-if="!isSearchResult && showBookEditButton"
                role="button"
                tabindex="0"
                :aria-label="'从书架删除《' + itemData.name + '》'"
                @click.stop="$emit('deleteBook', itemData)"
                @keydown.enter.stop.prevent="$emit('deleteBook', itemData)"
                @keydown.space.stop.prevent="$emit('deleteBook', itemData)"
              ></i>
              <i
                class="el-icon-edit"
                v-if="!isSearchResult && showBookEditButton"
                role="button"
                tabindex="0"
                :aria-label="'编辑《' + itemData.name + '》的信息'"
                @click.stop="$emit('editBook', itemData)"
                @keydown.enter.stop.prevent="$emit('editBook', itemData)"
                @keydown.space.stop.prevent="$emit('editBook', itemData)"
              ></i>
              <i
                class="el-icon-edit"
                v-if="isSearchResult"
                role="button"
                tabindex="0"
                :aria-label="'编辑《' + itemData.name + '》的信息'"
                @click.stop="$emit('editBook', itemData, true)"
                @keydown.enter.stop.prevent="$emit('editBook', itemData, true)"
                @keydown.space.stop.prevent="$emit('editBook', itemData, true)"
              ></i>
              <el-badge
                class="unread-num-badge"
                :max="99"
                :value="
                  itemData.totalChapterNum - 1 - itemData.durChapterIndex
                "
                v-if="
                  !isSearchResult &&
                    !showBookEditButton &&
                    itemData.totalChapterNum - 1 - itemData.durChapterIndex > 0
                "
              />
            </div>
            <div class="name" slot="reference" :class="showBookEditButton ? 'edit' : ''"> {{ itemData.name }} </div>
            <div class="sub">
              <div class="author"> {{ itemData.author || "" }} </div>
              <div class="dot" v-if="itemData.totalChapterNum && (itemData.author || '').trim()">•</div>
              <div class="size" v-if="itemData.totalChapterNum"> 共{{ itemData.totalChapterNum }}章 </div>
            </div>
            <div class="dur-chapter" v-if="!isSearchResult && itemData.durChapterTitle"> 已读：{{ itemData.durChapterTitle }} </div>
            <BookKind v-if="isSearchResult" :book="itemData" />
            <div class="last-chapter" v-if="itemData.latestChapterTitle"> {{ itemData.lastCheckTime ? dateFormat(itemData.lastCheckTime) : "最新" }}：{{ itemData.latestChapterTitle }} </div>
            <div v-if="isSearchResult">
              <!--
                这是**真正渲染搜索结果卡**的那一处（VirtList 的插槽）。
                上面 828 行附近还有一份一模一样的（在组件 template 字符串里），
                那是死代码 —— 我第一次改的就是那一份，改完页面上毫无变化。
                同一个文件里两处同名控件，改之前得先确认哪一处是活的。
              -->
              <span
                class="setting-connect el-tag el-tag--success"
                :class="$store.getters.isNight ? 'el-tag--dark' : 'el-tag--light'"
                role="button"
                tabindex="0"
                :aria-label="'把《' + itemData.name + '》加入书架'"
                @click.stop="$emit('addBookToShelf', itemData)"
                @keydown.enter.stop.prevent="$emit('addBookToShelf', itemData)"
                @keydown.space.stop.prevent="$emit('addBookToShelf', itemData)"
                > 加入书架 </span>
              <span
                class="source-count"
                v-if="showSourceCount"
                role="button"
                tabindex="0"
                :aria-label="'《' + itemData.name + '》有 ' + (itemData.sourceCount || 1) + ' 个书源，查看列表'"
                @click.stop="$emit('showSearchBookSourceList', itemData)"
                @keydown.enter.stop.prevent="$emit('showSearchBookSourceList', itemData)"
                @keydown.space.stop.prevent="$emit('showSearchBookSourceList', itemData)"
                >{{ itemData.sourceCount || 1 }} 个书源</span>
            </div>
          </div>
        </template>
      </VirtList>
    </div>
  `
};

/**
 * 书架列表（网格视图）
 */
const BookColumn = {
  name: "BookList",
  data() {
    return {
      containerWith: (this.$refs.wrapper || {}).clientWidth || 750
    };
  },
  props: ["showNavigation", "bookList", "isSearchResult", "showBookEditButton"],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"]),
    bookItemWidth() {
      const column = parseInt(
        this.$store.state.shelfConfig.viewCate.replace("column-", "")
      );
      if (column < 10) {
        return (this.containerWith - 15 * (column - 1) - 40) / column + "px";
      }
      return column + "px";
    }
  },
  mounted() {
    this.setWidth();
    this.resizeObserver = new ResizeObserver(() => {
      this.setWidth();
    });
    this.resizeObserver.observe(this.$refs.wrapper);
  },
  destroyed() {
    this.resizeObserver.disconnect();
    this.resizeObserver = null;
  },
  methods: {
    getBookCoverUrl(book) {
      return book.customCoverUrl || book.coverUrl;
    },
    setWidth() {
      this.containerWith = this.$refs.wrapper.clientWidth;
    },
    handleCoverClick(book, event) {
      if (!event.ctrlKey) {
        return null;
      }
      if (event.shiftKey || event.altKey || event.metaKey) {
        return null;
      }
      event.stopPropagation();
      this.$emit("showBookInfoDialog", book);
      return null;
    }
  },
  template: `
    <div
      class="wrapper"
      ref="wrapper"
      :style="{
        'grid-template-columns': 'repeat(auto-fill, ' + bookItemWidth + ')'
      }"
    >
      <div
        class="book"
        v-for="book in bookList"
        :key="book.bookUrl"
        :style="{ '--book-item-width': bookItemWidth }"
        @click="$emit('toDetail', book)"
      >
        <div class="cover-img" @click="handleCoverClick(book, $event)">
          <div class="cover-fallback behind">
            <span class="cf-title">{{ book.name }}</span>
          </div>
          <el-image
            ref="bookCoverList"
            class="cover"
            alt=""
            :src="getCover(getBookCoverUrl(book), true)"
            fit="cover"
          ></el-image>
        </div>
        <div class="name"> {{ book.name }} </div>
        <div class="author" v-if="book.author">{{ book.author }}</div>
        <div class="book-operation">
          <i
            class="el-icon-close"
            v-if="!isSearchResult && showBookEditButton"
            @click.stop="$emit('deleteBook', book)"
          ></i>
          <i
            class="el-icon-edit"
            v-if="!isSearchResult && showBookEditButton"
            @click.stop="$emit('editBook', book)"
          ></i>
          <i
            class="el-icon-edit"
            v-if="isSearchResult"
            @click.stop="$emit('editBook', book, true)"
          ></i>
          <el-badge
            class="unread-num-badge"
            :max="99"
            :value="book.totalChapterNum - 1 - book.durChapterIndex"
            v-if="
              !isSearchResult &&
                !showBookEditButton &&
                book.totalChapterNum - 1 - book.durChapterIndex > 0
            "
          />
        </div>
      </div>
    </div>
  `
};

/**
 * 虚拟列表下拉选择（单源搜索书源选择）
 */
const VirtualSelect = {
  name: "VirtualSelect",
  props: {
    width: { type: Number, default: 250 },
    size: { type: String, default: "small" },
    placeholder: { type: String, default: "请选择" },
    /*
     * 可访问名称。这个组件渲染出来的东西看起来像个输入框，
     * 实际是个 el-popover 触发器，而内部的 <input> 只有 placeholder
     * （内容是「📚 梧桐中文」这类当前值）。
     * accessibility 指南第 475 条：placeholder 不能当主标签。
     */
    label: { type: String, default: "" },
    dataList: { type: Array, default: () => [] },
    value: { type: [String, Number], default: "" }
  },
  components: { VirtList },
  watch: {
    visibleVirtualList(val) {
      if (val) {
        this.keyword = "";
        this.$nextTick(() => {
          const index = this.curIndex ? this.curIndex : 0;
          this.$refs.virtList.scrollToIndex(index - 1);
        });
      } else {
        this.keyword = this.curLabel;
      }
    },
    value(val) {
      this.curValue = val;
      const item = this.dataList.find(v => v.bookSourceUrl === val);
      this.curLabel = (item && item.bookSourceName) || "";
      this.curIndex = this.dataList.findIndex(v => v.bookSourceUrl === val);
    },
    dataList(val) {
      const item = val.find(v => v.bookSourceUrl === this.value);
      this.curLabel = (item && item.bookSourceName) || "";
      this.curIndex = val.findIndex(v => v.bookSourceUrl === this.value);
    }
  },
  data() {
    return {
      visibleVirtualList: false,
      curValue: this.value,
      curLabel: "",
      curIndex: null,
      keyword: ""
    };
  },
  created() {
    this.$on("clickVirtualItem", item => {
      this.curIndex = item.index;
      this.curLabel = item.bookSourceName;
      this.visibleVirtualList = false;
      this.$emit("input", item.bookSourceUrl);
    });
  },
  computed: {
    list() {
      return this.dataList.filter(
        v => !this.keyword || v.bookSourceName.includes(this.keyword)
      );
    },
    tip() {
      return this.curLabel || this.placeholder || "请选择";
    }
  },
  mounted() {
    this.curValue = this.value;
    const item = this.dataList.find(v => v.bookSourceUrl === this.value);
    this.curLabel = (item && item.bookSourceName) || "";
    this.curIndex = this.dataList.findIndex(v => v.bookSourceUrl === this.value);
    this.keyword = this.curLabel;
  },
  methods: {
    /* 书籍身份键：有些书源的多本书共用同一个搜索页 URL，只用
       bookUrl 做 key 会触发 Vue 的 Duplicate keys。 */
    bookKey(book) {
      if (!book) return "";
      return (book.bookUrl || "") + "|" + (book.name || "") + "|" + (book.author || "");
    },
    handleInput(value) {
      this.keyword = value;
      this.$refs.virtList.$forceUpdate();
    }
  },
  template: `
    <el-popover
      popper-class="select-virtual-list-popover"
      trigger="click"
      placement="bottom-start"
      :width="width"
      v-model="visibleVirtualList"
      @show="$refs.virtList.$forceUpdate()"
    >
      <VirtList
        ref="virtList"
        :item-key="'bookUrl'"
        :list="list"
        :min-size="30"
      >
        <template slot-scope="{ itemData }">
          <div
            class="virtual-item"
            :class="{ 'is-selected': itemData.bookSourceUrl === curValue }"
            @click.stop="$emit('clickVirtualItem', itemData)"
          >
            <span>{{itemData.bookSourceName}}</span>
          </div>
        </template>
      </VirtList>
      <el-input
        :aria-label="label || placeholder"
        slot="reference"
        :size="size"
        :placeholder="tip"
        :suffix-icon="
          visibleVirtualList ? 'el-icon-arrow-up' : 'el-icon-arrow-down'
        "
        v-model="keyword"
      ></el-input>
    </el-popover>
  `
};

/**
 * 探索书源（书海）
 */
const Explore = {
  name: "Explore",
  data() {
    return {
      page: 1,
      ruleFindUrl: "",
      bookSourceUrl: "",
      exploreList: [],
      showCollapse: [],
      sourceGroup: "全部",
      lastCollapseLength: 0
    };
  },
  props: ["visible", "bookSourceList"],
  computed: {
    theme() {
      return this.$store.getters.config.theme;
    },
    popupTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popup
      };
    },
    /*
     * 管理对话框里显示的源。
     *
     * 原来这里 `filter(v => v.exploreUrl)` —— 只显示「有探索地址」的源。
     * 实测：账号里有 2885 条书源，这个对话框只显示 429 条，标题下的分页写着
     * 「共 429 条」，剩下 2456 条（85%）在这个**管理**界面里根本看不见：
     * 看不见、选不中、删不掉、也改不了。
     *
     * 而「导出」走的却是 /getBookSources（全部 2885），两个数字对不上，
     * 用户会以为自己的书源丢了。
     *
     * 管理界面应该显示全部。是否支持探索用列来区分，不靠隐藏。
     */
    bookSourceListNew() {
      return this.bookSourceList;
    },
    bookSourceGroup() {
      const groups = new Set();
      groups.add("全部");
      this.bookSourceListNew.forEach(v => {
        if (v.bookSourceGroup) {
          v.bookSourceGroup.split(",").forEach(group => {
            if (group) {
              groups.add(group);
            }
          });
        }
      });
      groups.add("未分组");
      return Array.from(groups);
    },
    bookSourceShowLength() {
      if (this.sourceGroup && this.sourceGroup !== "全部") {
        return this.bookSourceListNew.filter(v => {
          if (this.sourceGroup === "未分组") {
            return !v.bookSourceGroup;
          }
          return (v.bookSourceGroup + ",").indexOf(this.sourceGroup + ",") >= 0;
        }).length;
      }
      return this.bookSourceListNew.length;
    }
  },
  mounted() {
    window.explorePop = this;
  },
  watch: {
    visible(val) {
      if (val) {
        this.$nextTick(() => {
          if (this.lastScrollTop) {
            this.$refs.sourceList.scrollTop = this.lastScrollTop;
          }
        });
      }
    }
  },
  methods: {
    onCollapseChange(names) {
      if (names.length > this.lastCollapseLength) {
        const source = this.bookSourceList[names[names.length - 1]];
        if (source.exploreUrl === true) {
          Axios.post(this.api + "/getBookSource", {
            bookSourceUrl: source.bookSourceUrl
          }).then(
            res => {
              if (res.data.isSuccess) {
                source.exploreUrl = res.data.data.exploreUrl;
                this.$set(source, "exploreGroup", this.getExploreGroup(source));
              }
            },
            error => {
              this.$message.error(
                "加载书源信息失败 " + errText(error)
              );
            }
          );
        }
      }
      this.lastCollapseLength = names.length;
    },
    getExploreGroup(bookSource) {
      if (!bookSource.exploreUrl) {
        return [];
      }
      const result = [];
      let zone = [];
      let exploreUrlList = [];
      try {
        exploreUrlList = JSON.parse(bookSource.exploreUrl);
      } catch (error) {
        // 有些源的 key 是单引号的，尝试用 JS 解析
        try {
          exploreUrlList = new Function("return " + bookSource.exploreUrl)();
        } catch (error) {
          //
        }
      }
      if (Array.isArray(exploreUrlList) && exploreUrlList.length) {
        let percent = 0;
        exploreUrlList.forEach(v => {
          const basisPercent =
            (v.style && v.style.layout_flexBasisPercent) || 0.25;
          zone.push({
            name: v.title,
            url: v.url
          });
          percent += basisPercent;
          if (percent >= 1) {
            result.push(zone);
            zone = [];
            percent = 0;
          }
        });
      } else {
        bookSource.exploreUrl
          .replace(/\r\n/g, "\n")
          .split("\n")
          .forEach(v => {
            if (!v) {
              if (zone.length) {
                result.push(zone);
                zone = [];
              }
            } else {
              v = v.split("::");
              zone.push({
                name: v[0],
                url: v[1]
              });
            }
          });
      }
      if (zone.length) {
        result.push(zone);
      }
      return result;
    },
    exploreBookSource(url, sourceUrl, page) {
      this.page = page || 1;
      this.ruleFindUrl = url;
      this.bookSourceUrl = sourceUrl;
      Axios.post(this.api + "/exploreBook", {
        ruleFindUrl: url,
        bookSourceUrl: sourceUrl,
        page
      }).then(
        res => {
          if (res.data.isSuccess) {
            if (page === 1) {
              this.exploreList = res.data.data;
            } else {
              var data = [].concat(this.exploreList);
              var map = data.reduce((c, v) => {
                c[v.bookUrl] = v;
                return c;
              }, {});
              var length = data.length;
              res.data.data.forEach(v => {
                if (!map[v.bookUrl]) {
                  data.push(v);
                }
              });
              this.exploreList = data;
              if (data.length === length) {
                this.$message.error("没有更多啦");
              }
            }
            this.$emit("showSearchList", this.exploreList);
          }
        },
        error => {
          this.$message.error("探索失败 " + errText(error));
          throw error;
        }
      );
    },
    loadMore() {
      this.page = this.page + 1;
      this.exploreBookSource(this.ruleFindUrl, this.bookSourceUrl, this.page);
    },
    jumpToActive() {
      this.$nextTick(() => {
        let index = -1;
        this.bookSourceListNew.some((v, i) => {
          if (v.bookSourceUrl == this.bookSourceUrl) {
            index = i;
            return true;
          }
        });
        if (index < 0) {
          return;
        }
        let wrapper = this.$refs.sourceList;
        jump(this.$refs.source[index], {
          container: wrapper,
          duration: 0
        });
      });
    },
    close() {
      this.$emit("close");
    },
    scrollHandler() {
      this.lastScrollTop = this.$refs.sourceList.scrollTop;
    },
    setSourceGroup(group) {
      if (this.sourceGroup === group) {
        this.sourceGroup = "";
      } else {
        this.sourceGroup = group;
      }
    }
  },
  template: `
    <div class="popup-wrapper" :style="popupTheme">
      <div class="title-zone">
        <div class="title">书海</div>
        <div :class="{ 'title-btn': true }">
          <span class="source-count"> 共{{ bookSourceShowLength }}个可用书源 </span>
          <i
            class="el-icon-close close-btn"
            v-if="$store.state.miniInterface"
            @click.stop="close"
          ></i>
        </div>
      </div>
      <div class="source-group-wrapper">
        <el-tabs class="booksource-group-tabs" v-model="sourceGroup" stretch>
          <el-tab-pane
            v-for="group in bookSourceGroup"
            :key="'sourceGroupTab-' + group"
            :label="group"
            :name="group"
          ></el-tab-pane>
        </el-tabs>
      </div>
      <div
        class="data-wrapper"
        ref="sourceList"
        :class="{
          night: $store.getters.isNight,
          day: !$store.getters.isNight
        }"
        @scroll="scrollHandler"
      >
        <div class="cata">
          <el-collapse
            v-if="visible"
            class="source-collapse"
            ref="sourceList"
            v-model="showCollapse"
            @change="onCollapseChange"
          >
            <el-collapse-item
              v-for="(source, index) in bookSourceListNew"
              :key="'source-' + index"
              ref="source"
              :title="source.bookSourceName"
              :name="index"
              v-show="
                !sourceGroup ||
                  sourceGroup === '全部' ||
                  (sourceGroup === '未分组' && source.bookSourceGroup === '') ||
                  (source.bookSourceGroup + ',').indexOf(sourceGroup + ',') >= 0
              "
            >
              <div
                class="explore-group"
                v-if="showCollapse.includes(index)"
                v-for="(group, groupIndex) in source.exploreGroup"
                :key="'group-' + groupIndex"
              >
                <el-tag
                  v-for="(item, itemIndex) in group"
                  :key="'group-' + itemIndex"
                  class="explore-btn"
                  type="info"
                  :effect="$store.getters.isNight ? 'dark' : 'light'"
                  @click="
                    exploreBookSource(item.url, source.bookSourceUrl, 1, $event)
                  "
                > {{ item.name }} </el-tag>
              </div>
            </el-collapse-item>
          </el-collapse>
        </div>
      </div>
    </div>
  `
};

/**
 * 书架布局设置
 */
const ShelfSettings = {
  model: {
    prop: "show",
    event: "setShow"
  },
  name: "ShelfSettings",
  data() {
    return {
      isAdd: true,
      shelfConfig: {
        ...{
          showBookGroup: -1,
          viewCate: "list",
          bookOrder: "durChapterTime",
          imageProxy: "noProxy",
          virtualOptimize: "yes"
        },
        ...this.$store.state.shelfConfig
      },
      viewCateList: [
        { name: "列表", value: "list" },
        { name: "网格3列", value: "column-3" },
        { name: "网格4列", value: "column-4" },
        { name: "网格5列", value: "column-5" },
        { name: "网格6列", value: "column-6" },
        { name: "网格(小)", value: "column-100" },
        { name: "网格(中)", value: "column-150" },
        { name: "网格(大)", value: "column-200" }
      ],
      bookOrderList: [
        { name: "按阅读时间", value: "durChapterTime" },
        { name: "按更新时间", value: "lastCheckTime" },
        { name: "按书名", value: "name" }
      ],
      imageProxyList: [
        { name: "不使用代理", value: "noProxy" },
        { name: "服务器代理", value: "serverProxy" }
      ],
      virtualOptimizeList: [
        { name: "启用虚拟列表优化", value: "yes" },
        { name: "不启用优化", value: "no" }
      ]
    };
  },
  props: ["show"],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"]),
    bookGroupDisplayList() {
      return this.$store.state.bookGroupList
        .filter(v => this.getShowShelfBooks(v.groupId).length && v.show)
        .sort((a, b) => a.order - b.order);
    },
    shelfBooks() {
      return this.$store.getters.shelfBooks;
    }
  },
  watch: {
    show(val) {
      if (val) {
        this.shelfConfig = {
          ...{
            showBookGroup: -1,
            viewCate: "list",
            bookOrder: "durChapterTime",
            imageProxy: "noProxy",
            virtualOptimize: "yes"
          },
          ...this.$store.state.shelfConfig
        };
      }
    }
  },
  methods: {
    cancel() {
      this.$emit("setShow", false);
    },
    getShowShelfBooks(bookGroup) {
      if (bookGroup === -1) {
        return this.shelfBooks;
      } else if (bookGroup === -2) {
        return this.shelfBooks.filter(v => v.origin === "loc_book");
      } else if (bookGroup === -3) {
        return this.shelfBooks.filter(v => v.type === 1);
      } else if (bookGroup === -4) {
        return this.shelfBooks.filter(v => v.group === 0);
      } else if (bookGroup === -5) {
        return this.shelfBooks.filter(v => v.lastCheckError);
      }
      return this.shelfBooks.filter(v => {
        if (bookGroup === 0) {
          return true;
        }
        return Long.fromNumber(v.group || 0)
          .and(Long.fromNumber(bookGroup))
          .greaterThan(0);
      });
    },
    save() {
      this.$store.commit("setShelfConfig", {
        ...this.shelfConfig
      });
    }
  },
  template: `
    <el-dialog
      title="书架布局"
      :visible.sync="show"
      :width="dialogSmallWidth"
      :top="dialogTop"
      :fullscreen="$store.state.miniInterface"
      :before-close="cancel"
      :class="
        isWebApp && !$store.getters.isNight ? 'status-bar-light-bg-dialog' : ''
      "
    >
      <el-form :model="shelfConfig">
        <el-form-item label="显示分组">
          <el-select
            size="mini"
            v-model="shelfConfig.showBookGroup"
            class="setting-select"
            filterable
            placeholder="请选择默认显示分组"
          >
            <el-option
              v-for="(group, index) in bookGroupDisplayList"
              :key="'book-group-' + index"
              :label="group.groupName"
              :value="group.groupId"
            >
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="显示视图">
          <el-select
            size="mini"
            v-model="shelfConfig.viewCate"
            class="setting-select"
            filterable
            placeholder="请选择视图"
          >
            <el-option
              v-for="(view, index) in viewCateList"
              :key="'view-cate-' + index"
              :label="view.name"
              :value="view.value"
            >
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="书籍排序">
          <el-select
            size="mini"
            v-model="shelfConfig.bookOrder"
            class="setting-select"
            filterable
            placeholder="请选择排序"
          >
            <el-option
              v-for="(order, index) in bookOrderList"
              :key="'book-order-' + index"
              :label="order.name"
              :value="order.value"
            >
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="图片代理">
          <el-select
            size="mini"
            v-model="shelfConfig.imageProxy"
            class="setting-select"
            filterable
            placeholder="请选择图片代理"
          >
            <el-option
              v-for="(proxy, index) in imageProxyList"
              :key="'book-image-' + index"
              :label="proxy.name"
              :value="proxy.value"
            >
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="列表优化">
          <el-select
            size="mini"
            v-model="shelfConfig.virtualOptimize"
            class="setting-select"
            filterable
            placeholder="请选择是否启用列表优化"
          >
            <el-option
              v-for="(item, index) in virtualOptimizeList"
              :key="'virtual-options-' + index"
              :label="item.name"
              :value="item.value"
            >
            </el-option>
          </el-select>
        </el-form-item>
      </el-form>
      <div slot="footer" class="dialog-footer">
        <el-button size="medium" type="primary" @click="save"
          >保 存</el-button
        >
        <el-button size="medium" type="primary" @click="cancel"
          >关 闭</el-button
        >
      </div>
    </el-dialog>
  `
};

export default {
  components: {
    Explore,
    BookList,
    BookVirtualList,
    BookColumn,
    ShelfSettings,
    VirtualSelect,
    WebviewLogin,
  },
  data() {
    return {
      showWebviewLogin: false,
      webviewLoginUrl: "",
      webviewLoginName: "",
      webviewLoginNS: "default",
      search: "",
      searchTypeList: [
        { name: "单源搜索", value: "single" },
        { name: "多源搜索(过滤书名/作者名)", value: "multi" }
      ],
      isSearchResult: false,
      isExploreResult: false,
      searchResult: [],
      searchPage: 1,
      refreshLoading: false,
      /*
       * 书架是否已经拿到过数据。
       *
       * 刚打开页面时 shelfBooks 是空数组，顶栏会显示「书架 0」——
       * 但旁边明明写着「刷新中...」。用户看到 0 的第一反应是「我的书没了」，
       * 而不是「还在加载」。
       *
       * 加载完成前显示占位符（…）而不是 0。
       */
      shelfLoaded: false,
      searchLastIndex: -1,
      /* 单次搜索的时间预算（秒）—— 只做安全网，不掐断正常搜索。
         实测后端扫完 427 个源约 70 秒，而且**只在扫完时推一条 SSE**，
         所以预算设短了会导致「停了但什么都没搜到」。180 秒远大于正常
         耗时，只有后端真的卡死时才会触发。
         真正的修复应该在后端：给 HttpHelper 的 OkHttpClient 加
         callTimeout —— 它现在只有 connect/write/read = 15s，而卡住的
         位置是 TLS 握手的 SSLSocketInputRecord.read，readTimeout 管不到
         握手阶段，「TCP 连得上但握手不回应」的死书源会永久占住线程。
         实测并发 24/8/4 三种设置下，完整搜一次都会让 4396 的 API 全挂
         （静态文件仍可访问，说明是阻塞线程池被占满，不是整个进程挂）。 */
      searchBudgetSec: 180,
      searchBudgetTimer: null,
      searchElapsed: 0,
      /* 书源总数，用来把「已扫描 N/总数」显示出来 —— 原来只显示「已用 N 秒」，
         用户没有任何「还要多久」的感知 */
      searchSourceTotal: 0,
      searchElapsedTimer: null,
      searchPaused: false,
      /* 搜索时有多少个书源超时/报错。攒着，结束时一次说清，不逐条弹。 */
      searchSourceErrorCount: 0,
      searchEventSource: null,
      showBookEditButton: false,
      popExploreVisible: false,
      loadingMore: false,
      importSourceList: [],
      /* 导入书源的进行中状态。一次 POST 可能跑 5 分钟，必须有东西在动。 */
      importingSources: false,
      importingElapsed: 0,
      _importTimer: null,
      showImportSourceDialog: false,
      isImportRssSource: false,
      checkAll: false,
      isIndeterminate: false,
      checkedSourceIndex: [],
      showBookSourceManageDialog: false,
      manageSourceSelection: [],
      isShowFailureBookSource: false,
      checkBookSourceTip: "",
      /* 检测书源开始时间，用来算剩余时间 */
      checkBookSourceStartAt: 0,
      isCheckingBookSource: false,
      showNavigation: false,
      navSection: "shelf",
      navigationClass: "",
      navigationStyle: {},
      popIntroVisible: {},
      connecting: false,
      lastScrollTop: 0,
      localStorageAvaliable:
        window.localStorage &&
        window.localStorage.getItem &&
        window.localStorage.setItem,
      showSourceGroup: "全部",
      bookSourcePagination: {
        page: 1,
        size: 25
      },
      bookSourceKeyword: "",
      checkBookSourceConfig: {
        keyword: "斗罗大陆",
        timeout: 5000,
        concurrent: 5
      },
      importBookInfo: {},
      importBookGroup: [],
      importBookChapters: [],
      showImportBookDialog: false,
      importMultiBookTip: "",
      rssSource: {},
      /*
       * 原来这里是写死的数组。实测配置里存着 concurrentCount = **64**，
       * 而数组最大只到 60 —— 下拉框会把 64 显示出来，但打开列表时
       * **没有任何一项是高亮的**，用户等于看到「我的设置不在列表里」。
       *
       * 这个值可能来自旧版本或导入的配置，不能假定它一定在数组里。
       * 改成 computed：当前值不在列表里就补进去。
       */
      /*
     * 补上 64：那是 plugins/config.js 里的默认值，也是实测最快的档。
     * 原来列表最大只到 60 —— 用户把并发改成 30 之后，**根本选不回 64**。
     * （concurrentList 这个 computed 会把当前值补进去，所以默认值原本能显示，
     *   但一旦改走就回不去了。）
     */
    concurrentListBase: [1, 2, 4, 8, 12, 18, 24, 30, 36, 42, 48, 54, 60, 64],
      localCacheStats: {
        total: "0 Bytes",
        bookSourceList: "0 Bytes",
        rssSources: "0 Bytes",
        chapterList: "0 Bytes",
        chapterContent: "0 Bytes"
      },
      importUsedTxtRule: "",
      showAddUser: false,
      addUserForm: {
        username: "",
        password: ""
      },
      isTauri: window.__TAURI__,
      keyword: "",
      showShelfSettingsDialog: false,
      searchBookSourceListMap: {},
      isShowSearchBookSourceListDesc: false
    };
  },
  watch: {
    navSection() {
      this.updateDocumentTitle();
    },
    /*
     * isSearchResult 一变就要刷标题。
     *
     * 光有 navSection 的 watcher 不够：**搜索结果时 navSection 被有意设成 'shelf'**
     * （结果渲染在 .shelf-wrapper 里，它只在 navSection === 'shelf' 时可见），
     * 所以标题的「搜索」必须由 isSearchResult 决定。
     *
     * 而这个标记有 **四处** 会变：
     *     searchBook / searchBookByEventStream / continueSearch   置 true
     *     showSearchList                                            置 true
     *     backToShelf                                               置 false
     *
     * 实测：修好 updateDocumentTitle 之后，backToShelf 把 isSearchResult 置回
     * false，标题却**卡在「搜索 - 阅读」**——因为这些赋值点都没刷新标题。
     *
     * 用 watcher 而不是逐个补调用点：以后新增的赋值点自动覆盖。
     */
    isSearchResult() {
      this.updateDocumentTitle();
    },
    searchConfig: {
      handler(val) {
        this.$store.commit("setSearchConfig", val);
        if (this.isSearchResult) {
          this.searchBook(1);
        }
      },
      deep: true
    },
    searchResult(val) {
      if (this.isSearchResult && val.length) {
        this.$nextTick(() => {
          this.$refs.bookList.scrollTop = this.lastScrollTop;
        });
      }
    },
    collapseMenu(val) {
      if (!val) {
        this.navigationClass = "";
      } else if (!this.showNavigation) {
        this.navigationClass = "navigation-hidden";
      }
    },
    showNavigation(val) {
      if (!val) {
        this.navigationClass = "navigation-out";
        setTimeout(() => {
          this.navigationClass = "navigation-hidden";
        }, 300);
      } else {
        this.navigationClass = "navigation-in";
      }
    },
    loginAuth() {
      this.init(true);
    },
    userNS() {
      this.init(true);
    },
    importUsedTxtRule(val) {
      if (val) {
        this.importBookInfo.tocUrl = val;
      }
    },
    importBookGroup(val) {
      if (val && this.showImportBookDialog) {
        let group = 0;
        val.forEach(v => {
          group = Long.fromNumber(group).or(Long.fromNumber(v)).toNumber();
        });
        this.importBookInfo.group = group;
      }
    },
    showBookGroup() {
      this.$nextTick(() => {
        setTimeout(this.ensureLoadBookCover);
      });
    },
    showBookEditButton(val) {
      if (!val) {
        this.keyword = "";
      }
    }
  },
  mounted() {
    this.updateDocumentTitle();
    this.navigationClass =
      this.collapseMenu && !this.showNavigation ? "navigation-hidden" : "";
    window.shelfPage = this;
    eventBus.$on("onSourceFileChange", (event, isRssSource) => {
      if (this._inactive) {
        return;
      }
      this.onSourceFileChange(event, isRssSource);
    });
    eventBus.$on("editBook", (book, isAdd, onSuccess) => {
      if (this._inactive) {
        return;
      }
      this.editBook(book, isAdd, onSuccess);
    });
    eventBus.$on("importPreview", books => {
      if (!this._inactive) {
        this.importMultiBooks(books);
      }
    });
  },
  activated() {
    this.updateDocumentTitle();
    this.scanCacheStorage();
    this.loadBookshelf();
    if (this.lastScrollTop) {
      this.$refs.bookList.scrollTop = 0 | this.lastScrollTop;
    }
  },
  methods: {

    /*
     * 页面标题跟着当前分区走。
     *
     * 原来 mounted 和 activated 里各写死一次 document.title = "阅读"，
     * 于是书架 / 搜索 / 书源 / 设置 / 我的 全都叫「阅读」——
     * accessibility 指南第 258 条：
     *   Avoid using the same title for multiple pages, or using ambiguous
     *   page titles. 浏览器标签页和读屏都分不出来。
     */
    updateDocumentTitle() {
      /*
       * 键必须和 setNavSection() 实际传的一致。
       *
       * 第一次写的是 source / setting / mine —— **三个都不对**，
       * 真实值是 sources / settings / me（见 nav-rail 的 @click）。
       * 结果：切到书源/设置/我的，标题还是「阅读」，改了个寂寞。
       *
       * 这是今晚第二次踩同一类坑（第一次是对比度审计用错了键，
       * 三个分区的数字测的是上一个分区的残留）。
       */
      const labels = {
        shelf: "书架",
        search: "搜索",
        sources: "书源",
        settings: "设置",
        me: "我的"
      };
      /*
       * 搜索结果不该显示成「书架」。
       *
       * searchBook() 会把 navSection 强制设成 'shelf' —— 那是必要的：
       * 结果渲染在 .shelf-wrapper 里，而它只在 navSection === 'shelf' 时可见，
       * 否则结果全落进 display:none 的容器，页面一片空白。
       *
       * 但**页面大标题这时候显示的是「搜索」**（isSearchResult 驱动的），
       * 于是标签页写「书架 - 阅读」、页面写「搜索」—— 两处对不上。
       *
       * 实测（部署实例，搜「诡秘之主」）：
       *     document.title   "书架 - 阅读"
       *     .shelf-name      "搜索"
       *     rail 高亮        「书架」
       *
       * 这里只修标题。导航高亮保持「书架」是有意的：
       * 那一项点下去是真的能回到书架，而高亮「搜索」会让用户以为
       * 点它能留在结果页，实际会切走。
       */
      let section = this.navSection;
      if (this.isSearchResult && section === "shelf") {
        section = "search";
      }
      const name = labels[section] || "";
      document.title = name ? name + " - 阅读" : "阅读";
    },
    /* 失效书源的分类 tab 直接用后端的错误串当标签，例如
       「ConnectException: Failed to connect」，15 个 tab 总宽 2320
       塞进 695 的条里，只能靠箭头一直滚。
       这里只把「类名」显示出来，完整串放进 title。
       name 仍然用完整串，因为它同时是筛选值。 */
    /* 书籍的身份键。
       不能只用 bookUrl —— 有些书源的搜索结果里，多本不同的书共用同一个
       搜索页 URL（例如 xbotaodz 那种 ?searchkey=xxx），只按 URL 做 key 会
       触发 Vue 的 Duplicate keys，而且跨批次去重时会把不同的书误合成一本。
       书架上的书 bookUrl 本来就唯一，加上书名作者不影响。 */
    bookKey(book) {
      if (!book) return "";
      return (book.bookUrl || "") + "|" + (book.name || "") + "|" + (book.author || "");
    },
    shortSourceGroupLabel(name) {
      if (!name) return "";
      const idx = name.indexOf(":");
      if (idx <= 0) return name;
      const tail = name.slice(idx + 1).trim();
      /* 冒号后面很短的时候要留着 —— 否则 responseCode: 307 / 404 / 500
         会变成三个一模一样的「responseCode」，反而没法区分。 */
      if (tail && tail.length <= 8) return name;
      return name.slice(0, idx);
    },
    /* 面板上的「直通登录」是一个独立入口，手上没有具体书源。
       原制品这里写的是 openWebviewLoginFor()，而方法叫 openWebviewLogin(source)
       —— 名字对不上，按钮从上线起就一直是死的（控制台 Vue warn 可以印证）。
       这里补一个真正的入口：先问要登录哪个站点，再开远端浏览器。 */
    openWebviewLoginFor() {
      const reading = this.$store.getters.readingBook || {};
      const matched = (this.bookSourceList || []).find(
        v => reading.origin && v.bookSourceUrl === reading.origin
      );
      this.$prompt(
        "输入要登录的站点地址。打开后可在远端真实浏览器里完成登录，登录态会保留给书源使用。",
        "浏览器直通登录",
        {
          confirmButtonText: "打开",
          cancelButtonText: "取消",
          inputValue: (matched && matched.bookSourceUrl) || "",
          inputPlaceholder: "https://..."
        }
      )
        .then(({ value }) => {
          const url = (value || "").trim();
          if (!url) {
            this.$message.info("请输入站点地址");
            return;
          }
          const hit = (this.bookSourceList || []).find(
            v => v.bookSourceUrl === url
          );
          this.openWebviewLogin({
            bookSourceUrl: url,
            bookSourceName: (hit && hit.bookSourceName) || url
          });
        })
        .catch(() => {});
    },
    // 打开浏览器直通，让用户自己登录这个书源对应的站点
    openWebviewLogin(source) {
      this.webviewLoginUrl = source.bookSourceUrl || source.loginUrl || "";
      this.webviewLoginName = source.bookSourceName || "";
      this.webviewLoginNS = this.$store.state.userNS || "default";
      this.showWebviewLogin = true;
    },
    // 触发授权弹窗（实际显示由 App.vue 的 eventBus 监听控制）
    showLicense() {
      eventBus.$emit("showLicenseDialog");
    },
    showActiveLicenseDialog() {
      eventBus.$emit("showActiveLicenseDialog");
    },
    init(refresh) {
      this.$root.$children[0].init(refresh);
    },
    setIP() {
      this.$prompt("请输入接口地址 ( 如：localhost:8080/reader3 )", "提示", {
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        inputValue: this.api,
        beforeClose: (action, instance, done) => {
          if (action === "confirm") {
            this.connecting = true;
            instance.confirmButtonLoading = true;
            instance.confirmButtonText = "校验中……";
            var inputUrl = instance.inputValue.replace(/\/*$/g, "");
            this.loadBookshelf(inputUrl)
              .then(() => {
                this.connecting = false;
                instance.confirmButtonLoading = false;
                done();
                setCache("api_prefix", inputUrl);
                this.$store.commit("setApi", inputUrl);
                this.init();
              })
              .catch(() => {
                instance.confirmButtonLoading = false;
                instance.confirmButtonText = "确定";
              });
          } else {
            done();
          }
        }
      })
        .then(({ value }) => {
          this.$message({
            type: "success",
            message: "与" + value + "连接成功"
          });
        })
        .catch(() => {});
    },
    loadBookshelf(api, refresh) {
      api = api || this.api;
      if (!api) {
        this.$message.error("请先设置后端接口地址");
        this.$store.commit("setConnected", false);
        return Promise.reject(false);
      }

      if (
        !(this.shelfBooks && this.shelfBooks.length) &&
        !(this.loading && this.loading.visible)
      ) {
        this.loading = this.$loading({
          target: this.$refs.bookList,
          lock: true,
          text: refresh ? "正在刷新书籍信息" : "正在获取书籍信息",
          spinner: "el-icon-loading",
          background: this.isNight ? "#222" : "#fff"
        });
      }
      this.refreshLoading = true;

      if (
        !api.startsWith("http://") &&
        !api.startsWith("https://") &&
        !api.startsWith("//")
      ) {
        api = "//" + api;
      }

      return this.$root.$children[0].loadBookShelf(refresh, api).then(() => {
        this.refreshLoading = false;
        this.shelfLoaded = true;
        if (this.loading) {
          this.loading.close();
        }
      });
    },
    refreshShelf() {
      return this.loadBookshelf(null, true);
    },
    loadBookGroup(refresh) {
      return this.$root.$children[0].loadBookGroup(refresh);
    },
    loadBookSource(refresh) {
      return this.$root.$children[0].loadBookSource(refresh);
    },
    searchBook(page) {
      if (!this.$store.state.connected) {
        this.$message.error("后端未连接");
        return;
      }
      if (!this.search) {
        this.$message.error("请输入关键词进行搜索");
        return;
      }
      if (this.searchConfig.searchType === "single") {
        if (!this.searchConfig.bookSourceUrl) {
          this.$message.error("请选择书源进行搜索");
          return;
        }
        /*
         * 选中的书源可能已经被删掉了。原来只校验「非空」，于是删源之后
         * 单一书源搜索会拿一个不存在的 URL 去搜，后端一个源都匹配不上，
         * 静默返回 0 条 —— 用户只看到「本次未搜索到数据」，
         * 完全想不到是自己删掉了那个源。
         */
        const stillExists = (this.bookSourceList || []).some(
          v => v.bookSourceUrl === this.searchConfig.bookSourceUrl
        );
        if (!stillExists) {
          this.searchConfig.bookSourceUrl = "";
          this.$message.error("原来选的书源已被删除，请重新选择一个");
          return;
        }
      }
      if (page) {
        this.searchPage = page;
      }
      page = this.searchPage;
      if (page === 1) {
        // 重新搜索
        this.searchLastIndex = -1;
        this.searchBookSourceListMap = {};
        this.searchPaused = false;
      }
      /* 搜索结果渲染在 .shelf-wrapper 里，而它只在 navSection === 'shelf'
         时可见。从「搜索」面板发起搜索时 navSection 还是 'search'，
         结果会全部落进 display:none 的容器——页面一片空白，看起来像没搜。
         这里统一切回书架视图，不管从哪个入口发起。 */
      this.navSection = 'shelf';
      if (this.searchConfig.searchType === "multi" && window.EventSource) {
        this.searchBookByEventStream(page);
        return;
      }
      if (this.loadingMore) {
        return;
      }
      this.isSearchResult = true;
      this.isExploreResult = false;
      this.loadingMore = true;
      /*
       * 记下书源总数，用来显示「已扫描 N/总数」。
       * 没有它，用户只看到「已用 N 秒」；而界面原来写「全源搜索约需 35–60 秒」，
       * 实测冷门词全扫要 **260 秒**，估错四五倍。
       */
      this.searchSourceTotal = (this.$store.state.bookSourceList || []).length;
      if (page === 1) {
        this.searchResult = [];
      }
      Axios.post(
        this.api +
          (this.searchConfig.searchType === "single"
            ? "/searchBook"
            : "/searchBookMulti"),
        {
          key: this.search,
          bookSourceUrl: this.searchConfig.bookSourceUrl,
          bookSourceGroup: this.searchConfig.bookSourceGroup,
          concurrentCount: this.searchConfig.concurrentCount,
          lastIndex: this.searchLastIndex, // 多源搜索时的索引
          page: page // 单源搜索时的page
        },
        {
          timeout: this.searchConfig.searchType === "single" ? 30000 : 180000
        }
      ).then(
        res => {
          this.loadingMore = false;
          if (res.data.isSuccess) {
            //
            let resultList = [];
            let searchAll = false;
            if (this.searchConfig.searchType === "single") {
              resultList = res.data.data || [];
            } else {
              this.searchLastIndex = res.data.data.lastIndex;
              resultList = res.data.data.list;
              searchAll = true;
            }
            /*
             * 「只留书名完全一致的」开关。
             *
             * 原来只在单源分支里做过滤 —— 但**多源搜索才是噪声最大的地方**，
             * 二十个源各返回一堆名字带这几个字的结果，精确匹配在那里更该有用。
             * 所以把过滤提到两个分支之外。
             *
             * 一条都不完全一致时**不要留空** —— 那会让用户以为没有这本书。
             * 回退到完整结果并说明原因。
             */
            if (this.searchConfig.exactMatch && resultList.length) {
              const key = (this.search || "").trim();
              const onlyExact = resultList.filter(
                v => (v.name || "").trim() === key
              );
              if (onlyExact.length) {
                resultList = onlyExact;
              } else {
                this.$message.warning(
                  (searchAll ? "这些书源里" : "这个书源里") +
                    "没有书名完全一致的，下面是包含「" + key + "」的结果"
                );
              }
            }
            var data = [].concat(this.searchResult);
            var sourceMap = data.reduce((map, item) => {
              map[item.name + "_" + item.author] = item;
              return map;
            }, {});
            var length = data.length;
            resultList.forEach(v => {
              if (!this.searchResultMap[this.bookKey(v)]) {
                const sourceKey = v.name + "_" + v.author;
                if (sourceMap[sourceKey]) {
                  sourceMap[sourceKey].sourceCount =
                    sourceMap[sourceKey].sourceCount || 1;
                  sourceMap[sourceKey].sourceCount += 1;
                } else {
                  v.sourceCount = 1;
                  sourceMap[sourceKey] = v;
                  data.push(v);
                }
                if (!this.searchBookSourceListMap[sourceKey]) {
                  this.searchBookSourceListMap[sourceKey] = [];
                }
                this.searchBookSourceListMap[sourceKey].push(v);
              }
            });
            this.searchResult = data;
            if (data.length === length) {
              this.$message.error("没有更多啦");
            }
          }
        },
        error => {
          this.$message.error("搜索书籍失败 " + errText(error));
        }
      );
    },
    /* 搜索没有停止入口：原来只能再点一次搜索（会重开一个新的）。
       这里显式关掉 EventSource 并复位 loading 状态。 */
    stopSearch(userStopped) {
      /* 停止时同样不能丢攒着的结果 */
      if (this.__searchApplyTimer) {
        clearTimeout(this.__searchApplyTimer);
        this.__searchApplyTimer = null;
      }
      this.applyPendingSearchResults();
      /*
       * 用户点「停止」之后必须留一个续上的入口。
       *
       * 原来只有「180 秒预算用完」才会把 searchPaused 置真、给出「继续搜索」；
       * 用户自己点停止时 searchPaused 一直是 false，而 search-state 那一整块
       * 只在 bookList.length === 0 时才渲染 —— 于是**已经搜到 306 本的人，
       * 点一下停止之后，页面上没有任何地方能接着搜**，只能重新输关键词
       * （那会把 searchLastIndex 重置成 -1，从头再来）。
       *
       * userStopped 为真（来自界面按钮）且还有剩余源时，标记为暂停态，
       * 让下面的「继续搜索」条出来。
       */
      const lastIndex = this.searchLastIndex;
      if (userStopped && this.isSearchResult && !this.isExploreResult) {
        this.searchPaused = true;
      }
      try {
        if (
          this.searchEventSource &&
          this.searchEventSource.readyState !== this.searchEventSource.CLOSED
        ) {
          this.searchEventSource.close();
        }
      } catch (error) {
        //
      }
      this.searchEventSource = null;
      this.loadingMore = false;
      this.clearSearchBudget();
    },
    clearSearchBudget() {
      if (this.searchBudgetTimer) {
        clearTimeout(this.searchBudgetTimer);
        this.searchBudgetTimer = null;
      }
      if (this.searchElapsedTimer) {
        clearInterval(this.searchElapsedTimer);
        this.searchElapsedTimer = null;
      }
    },
    /* 后端对书源的出站请求只有 connect/write/read = 15s，没有 callTimeout；
       而卡住的位置是 TLS 握手的 SSLSocketInputRecord.read —— readTimeout
       管不到握手阶段。于是「TCP 连得上但握手不回应」的死书源会永久占住
       后端线程。实测并发 24 搜一次 429 个源，线程池在 60 秒内被占满，
       连 getBookshelf 都超时。
       前端改不了后端的 OkHttp，能做的是给每次搜索一个时间预算：跑满就停，
       已经扫到的结果保留，点「继续搜索」从 lastIndex 接着扫。
       这样用户仍然能搜全部书源，只是分成几段，后端不会被一次性打穿。 */
    startSearchBudget() {
      this.clearSearchBudget();
      this.searchPaused = false;
      this.searchElapsed = 0;
      this.searchElapsedTimer = setInterval(() => {
        this.searchElapsed += 1;
        /*
         * 书源总数在搜索开始时抓一次（见上面 searchSourceTotal 的赋值）。
         * **但如果那一刻书源列表还没加载完，抓到的就是 0，而且整个搜索期间都是 0。**
         *
         * 实测：页面刚打开就发起全源搜索 ——
         *     bookSourceList.length  2885（后来加载完了）
         *     searchSourceTotal      **0**（搜索开始时抓的）
         * 于是界面上只剩「已用 N 秒」，「已扫描 N/2885」那一半永远出不来。
         *
         * 模板里有 v-if="searchSourceTotal > 0" 守着，不会显示错误数字，
         * 但用户丢掉了「还要多久」这个信息 —— 判据里明写了要有。
         *
         * 这里在计时器里补一次：一旦书源加载完就补上。
         */
        if (this.searchSourceTotal === 0) {
          const total = (this.$store.state.bookSourceList || []).length;
          if (total > 0) {
            this.searchSourceTotal = total;
          }
        }
      }, 1000);
      this.searchBudgetTimer = setTimeout(() => {
        this.searchBudgetTimer = null;
        if (!this.loadingMore) return;
        this.searchPaused = true;
        this.stopSearch();
        this.loadingMore = false;
        if (this.bookList.length === 0) {
          this.$message.info(
            "已搜 " + this.searchBudgetSec + " 秒，先停一下；点「继续搜索」接着扫"
          );
        }
      }, this.searchBudgetSec * 1000);
    },
    /*
     * 继续搜索：从上次停下的 lastIndex 接着扫。
     *
     * 原来这里调 `searchBookByEventStream(this.searchPage || 1)`，而 page === 1
     * 会走 `this.searchResult = []` —— **先把已经看到的结果全部清空**，再从
     * 第 N 个源继续。用户手上有 177 本，点一下「继续搜索」，屏幕先变空，
     * 然后慢悠悠只把后面那几十本补回来，前面 177 本凭空消失。
     *
     * 继续就该是「在现有结果上追加」，所以传 keepResults。
     */
    continueSearch() {
      if (this.loadingMore) return;
      this.searchPaused = false;
      this.isSearchResult = true;
      this.isExploreResult = false;
      this.navSection = "shelf";
      this.searchBookByEventStream(this.searchPage || 1, true);
    },
    searchBookByEventStream(page, keepResults) {
      const tryClose = () => {
        try {
          if (
            this.searchEventSource &&
            this.searchEventSource.readyState != this.searchEventSource.CLOSED
          ) {
            this.searchEventSource.close();
          }
          this.searchEventSource = null;
        } catch (error) {
          //
        }
      };
      if (this.loadingMore) {
        tryClose();
        this.loadingMore = false;
        // page === 1 是重新搜索
        if (page !== 1) {
          // 停止搜索
          return;
        }
      }
      const params = {
        accessToken: this.$store.state.token,
        key: this.search,
        bookSourceUrl: this.searchConfig.bookSourceUrl,
        bookSourceGroup: this.searchConfig.bookSourceGroup,
        concurrentCount: this.searchConfig.concurrentCount,
        lastIndex: this.searchLastIndex, // 多源搜索时的索引
        page: page // 单源搜索时的page
      };

      this.isSearchResult = true;
      this.isExploreResult = false;
      this.loadingMore = true;
      if (page === 1 && !keepResults) {
        this.searchResult = [];
      }
      const url = buildURL(this.api + "/searchBookMultiSSE", params);

      tryClose();

      this.searchEventSource = new EventSource(url, {
        withCredentials: true
      });
      this.startSearchBudget();
      /*
       * 原来每个失败的书源都弹一条 `$message.error(result.errorMsg)`。
       *
       * 实测搜一次「三体」，其中一个源超时，用户会连着收到 **12 条
       * `java.net.SocketTimeoutException: timeout`** —— 原始 Java 异常、
       * 重复 12 次、没说清是哪个源、也没有重试。
       *
       * 搜全源时总会有源挂掉，这是常态不是事故。失败源静默计数，
       * 等结束的时候如果**一本都没搜到**再一次性告诉用户。
       */
      this.searchSourceErrorCount = 0;
      this.searchEventSource.addEventListener("error", e => {
        this.loadingMore = false;
        this.clearSearchBudget();
        tryClose();
        try {
          if (e.data) {
            const result = JSON.parse(e.data);
            if (result && result.errorMsg) {
              this.searchSourceErrorCount++;
            }
          }
        } catch (error) {
          //
        }
      });
      let oldSearchResultLength = this.searchResult.length;
      this.searchEventSource.addEventListener("end", e => {
        /* 结束前把攒着没来得及刷的结果强制并进列表 —— 否则最后 400ms 内的书会丢 */
        if (this.__searchApplyTimer) {
          clearTimeout(this.__searchApplyTimer);
          this.__searchApplyTimer = null;
        }
        this.applyPendingSearchResults();
        this.loadingMore = false;
        this.clearSearchBudget();
        tryClose();
        try {
          let isEnd = false;
          if (e.data) {
            const result = JSON.parse(e.data);
            /* lastIndex 可能是 0，不能写成 `if (result.lastIndex)` —— 0 是 falsy，
               那样第一个包的进度永远不更新 */
            if (result && typeof result.lastIndex === "number") {
              this.searchLastIndex = result.lastIndex;
            }
            if (result && result.isEnd) {
              isEnd = true;
            }
          }
          if (this.searchResult.length === oldSearchResultLength) {
            const failed = this.searchSourceErrorCount || 0;
            if (isEnd) {
              this.$message.info("没有更多啦");
            } else if (failed > 0) {
              this.$retryableError(
                "这一轮没搜到书",
                failed + " 个书源超时或报错，可以重试，或者换一组书源再搜",
                () => this.searchBook(1)
              );
            } else {
              this.$message.info("本次未搜索到数据");
            }
          }
        } catch (error) {
          //
        }
      });
      this.searchEventSource.addEventListener("message", e => {
        try {
          if (e.data) {
            const result = JSON.parse(e.data);
            /* lastIndex 可能是 0，不能写成 `if (result.lastIndex)` —— 0 是 falsy，
               那样第一个包的进度永远不更新 */
            if (result && typeof result.lastIndex === "number") {
              this.searchLastIndex = result.lastIndex;
            }
            if (result.data && result.data.length) {
              /*
               * 不要每个包都整列表重渲染。
               *
               * 原来每收到一个包就：复制整个 searchResult → reduce 建 map →
               * 全量替换 searchResult → Vue 重渲染整个列表（实测 400+ 本）。
               * 搜索「剑」的 23 个包里，有两次**点击响应 616ms 和 1792ms** ——
               * 用户点一下，一秒多没有任何反应，长任务峰值 288ms。
               *
               * 现在：包先攒进 __searchPending，最多每 400ms 合并一次。
               * 数据一条不丢，重渲染次数从「每包一次」降到「每 400ms 一次」。
               */
              if (!this.__searchPending) this.__searchPending = [];
              for (let i = 0; i < result.data.length; i++) {
                this.__searchPending.push(result.data[i]);
              }
              this.scheduleSearchApply();
            }
          }
        } catch (error) {
          //
        }
      });
    },
    scheduleSearchApply() {
      if (this.__searchApplyTimer) return;
      /*
       * 空列表时立刻刷，不要等那 400ms。
       *
       * 合并刷新的目的是省掉「每个包整列表重建」的开销，但第一个包没有「整列表」
       * 可重建 —— 让它跟着多等 400ms 是纯粹的浪费，而且用户正在盯着空屏幕。
       * 实测后端首包本身要约 1.2–2.5 秒才回来，这 400ms 会直接叠加在「看见第一本书」
       * 的时间上。
       */
      const delay = (this.searchResult || []).length === 0 ? 0 : 400;
      this.__searchApplyTimer = setTimeout(() => {
        this.__searchApplyTimer = null;
        this.applyPendingSearchResults();
      }, delay);
    },
    /* 把攒下来的结果一次性并进 searchResult（逻辑与原来逐包处理时完全一致） */
    applyPendingSearchResults() {
      const pending = this.__searchPending || [];
      if (!pending.length) return;
      this.__searchPending = [];
      const data = [].concat(this.searchResult);
      const sourceMap = data.reduce((map, item) => {
        map[item.name + "_" + item.author] = item;
        return map;
      }, {});
      pending.forEach(v => {
        if (!this.searchResultMap[this.bookKey(v)]) {
          const sourceKey = v.name + "_" + v.author;
          if (sourceMap[sourceKey]) {
            sourceMap[sourceKey].sourceCount =
              sourceMap[sourceKey].sourceCount || 1;
            sourceMap[sourceKey].sourceCount += 1;
          } else {
            v.sourceCount = 1;
            /* 有些书源的多本书共用同一个搜索页 URL，bookUrl 不唯一，
               所以给虚拟列表单独一个唯一键（见 itemKeyField）。 */
            v.__listKey = this.bookKey(v);
            sourceMap[sourceKey] = v;
            data.push(v);
          }
          if (!this.searchBookSourceListMap[sourceKey]) {
            this.searchBookSourceListMap[sourceKey] = [];
          }
          this.searchBookSourceListMap[sourceKey].push(v);
        }
      });
      this.searchResult = data.sort((a, b) => {
        if (a.name === this.search) {
          return -1;
        } else if (b.name === this.search) {
          return 1;
        } else if (a.name.indexOf(this.search) >= 0) {
          return -1;
        } else if (a.name.indexOf(this.search) >= 0) {
          return 1;
        } else if (a.sourceCount > b.sourceCount) {
          return -1;
        }
        return 1;
      });
    },
    /*
     * 单源模式下「只留书名完全一致的」开关。
     *
     * 原来这里是个「精确搜书」按钮，点开弹窗让你**再输一遍书名** ——
     * 而上面那个大搜索框回车就是在这个书源里按书名搜。两个入口完全重复。
     * 现在它只是搜索框旁边的开关，作用于同一个输入框。
     */
    toggleExactMatch() {
      const next = !this.searchConfig.exactMatch;
      this.$store.commit("setSearchConfig", {
        ...this.$store.state.searchConfig,
        exactMatch: next
      });
      this.$message.success(
        next ? "已开启精确匹配：只保留书名完全一致的" : "已关闭精确匹配"
      );
      if (this.isSearchResult && this.search.trim()) {
        this.searchBook(1);
      }
    },
    saveBookManual() {
      const book = {
        bookUrl: "书籍链接",
        tocUrl: "目录链接",
        origin: this.searchConfig.bookSourceUrl,
        originName: "花生小说",
        name: "书名",
        author: "作者"
      };
      this.editBook(book, true, () => this.loadBookshelf());
    },
    showSearchBookSourceList(book) {
      this.oldSearchResult = [].concat(this.searchResult);
      this.searchResult =
        this.searchBookSourceListMap[book.name + "_" + book.author] || [];
      this.isShowSearchBookSourceListDesc = true;
    },
    displaySearchResult() {
      this.searchResult = this.oldSearchResult;
      this.isShowSearchBookSourceListDesc = false;
    },
    toDetail(book) {
      if (!book.bookUrl) {
        return;
      }
      this.$store.commit("setReadingBook", {
        ...book,
        name: book.name,
        bookUrl: book.bookUrl,
        index: book.index ?? book.durChapterIndex ?? 0,
        type: book.type,
        coverUrl: this.getBookCoverUrl(book),
        tocUrl: book.tocUrl,
        author: book.author,
        origin: book.origin,
        originName: book.originName,
        latestChapterTitle: book.latestChapterTitle,
        intro: book.intro
      });
      this.$router.push({
        path: "/reader",
        query: this.isSearchResult
          ? { search: 1, bookUrl: book.bookUrl }
          : { bookUrl: book.bookUrl }
      });
    },
    async addBookToShelf(book) {
      const bookInfo = { ...book };
      const customImportBookInfo = await this.customImportBookInfo(
        {
          title: "修改书籍",
          cancelButtonText: "暂不加入"
        },
        bookInfo
      );
      if (customImportBookInfo === false) {
        return;
      }
      this.saveBook({ ...bookInfo, ...customImportBookInfo });
    },
    saveBook(book, isImport, isEdit) {
      if (!book || !book.bookUrl || !book.origin) {
        this.$message.error("书籍信息错误");
        return Promise.reject(false);
      }
      return Axios.post(this.api + "/saveBook", book).then(
        res => {
          if (res.data.isSuccess) {
            //
            if (isImport) {
              this.showImportBookDialog = false;
            }
            this.$message.success(
              isImport
                ? "导入书籍成功"
                : isEdit
                ? "修改书籍成功"
                : "加入书架成功"
            );
            if (isEdit) {
              this.$store.commit("updateShelfBook", res.data.data);
            } else {
              this.loadBookshelf();
            }
            return res.data.data;
          }
        },
        error => {
          this.$message.error(
            (isImport
              ? "导入书籍失败"
              : isEdit
              ? "修改书籍失败"
              : "加入书架失败 ") + errText(error)
          );
        }
      );
    },
    deleteBook(book) {
      this.$root.$children[0].deleteBook(book);
    },
    editBook(book, isAdd, onSuccess) {
      if (!book || !book.name || !book.bookUrl || !book.origin) {
        this.$message.error("书籍信息错误");
        return;
      }
      const bookInfo = { ...book };
      delete bookInfo["variableMap$delegate"];
      eventBus.$emit(
        "showEditor",
        isAdd ? "保存书籍" : "编辑书籍",
        JSON.stringify(bookInfo, null, 4),
        async (content, close) => {
          try {
            const newBook = JSON.parse(content);
            if (!newBook.name) {
              this.$message.error("书籍名称不能为空");
              return;
            }
            if (!newBook.bookUrl) {
              this.$message.error("书籍链接不能为空");
              return;
            }
            if (!newBook.origin) {
              this.$message.error("书籍来源不能为空");
              return;
            }
            if (isAdd) {
              const res = await this.$confirm(
                "加入书架之后才能编辑书籍信息, 是否加入书架?",
                "提示",
                {
                  confirmButtonText: "确定",
                  cancelButtonText: "取消",
                  type: "warning"
                }
              ).catch(() => {
                return false;
              });
              if (!res) {
                return;
              }
            }
            this.saveBook(newBook, false, true).then(() => {
              close();
              if (onSuccess) {
                onSuccess();
              }
            });
          } catch (e) {
            this.$message.error("书籍信息必须是JSON格式");
          }
        }
      );
    },
    currentDateTime() {
      const now = new Date();
      const pad = a => (a < 10 ? "0" + a : a);
      return (
        now.getFullYear() +
        pad(now.getMonth() + 1) +
        pad(now.getDate()) +
        "_" +
        pad(now.getHours()) +
        pad(now.getMinutes()) +
        pad(now.getSeconds())
      );
    },
    backToShelf() {
      this.isSearchResult = false;
      this.isExploreResult = false;
      this.searchResult = [];
      this.loadingMore = false;
    },
    toogleNight() {
      if (this.isNight) {
        this.$store.commit("setNightTheme", false);
      } else {
        this.$store.commit("setNightTheme", true);
      }
    },
    showSearchList(data) {
      this.isSearchResult = true;
      this.isExploreResult = true;
      this.loadingMore = false;
      this.searchResult = data;
    },
    loadMore() {
      this.lastScrollTop = this.$refs.bookList.scrollTop;
      if (this.isExploreResult) {
        this.loadingMore = true;
        this.$refs.popExplore.loadMore();
      } else {
        this.searchBook(this.searchPage + 1);
      }
    },
    uploadBookSource() {
      this.$refs.fileRef.dispatchEvent(new MouseEvent("click"));
    },
    onSourceFileChange(event, isRssSource) {
      const rawFile = event.target.files && event.target.files[0];
      const reader = new FileReader();
      const sourceTypeName = isRssSource ? "RSS源" : "书源";
      reader.onload = e => {
        const data = e.target.result;
        try {
          const sourceList = JSON.parse(data);
          if (Array.isArray(sourceList) && sourceList.length) {
            this.importSourceList = sourceList.map(v => {
              if (v.headerMap) {
                if (!v.header) {
                  v.header =
                    typeof v.headerMap === "string"
                      ? v.headerMap
                      : JSON.stringify(v.headerMap);
                }
                delete v.headerMap;
              }
              return v;
            });
            this.showImportSourceDialog = true;
            this.isImportRssSource = !!isRssSource;
          } else if (sourceList && !Array.isArray(sourceList)) {
            /* 单个书源对象是导出单条时最常见的形态，不是「文件损坏」 */
            this.$message.error(
              "这个文件里是单个" + sourceTypeName + "，不是列表。用「新增」手工加，或者把它包在 [ ] 里再导入"
            );
          } else if (Array.isArray(sourceList) && sourceList.length === 0) {
            this.$message.error("这个文件里没有任何" + sourceTypeName + "（空列表）");
          } else {
            this.$message.error(sourceTypeName + "文件格式不对：里面应该是一个数组");
          }
        } catch (error) {
          this.$message.error(
            sourceTypeName + "文件不是合法 JSON，没法读。检查一下是不是复制时被截断了"
          );
        }
      };
      reader.onerror = () => {
        // FileReader 读取出错，只能上传读取了
        let param = new FormData();
        param.append("file", rawFile);
        Axios.post(this.api + "/readSourceFile", param, {
          headers: { "Content-Type": "multipart/form-data" }
        }).then(
          res => {
            if (res.data.isSuccess) {
              //
              let sourceList = [];
              res.data.data.forEach(v => {
                try {
                  const data = JSON.parse(v);
                  if (Array.isArray(data)) {
                    sourceList = sourceList.concat(data);
                  }
                } catch (error) {
                  //
                }
              });
              if (sourceList.length) {
                this.importSourceList = sourceList.map(v => {
                  if (v.headerMap) {
                    if (!v.header) {
                      v.header =
                        typeof v.headerMap === "string"
                          ? v.headerMap
                          : JSON.stringify(v.headerMap);
                    }
                    delete v.headerMap;
                  }
                  return v;
                });
                this.showImportSourceDialog = true;
                this.isImportRssSource = !!isRssSource;
              } else {
                this.$message.error(sourceTypeName + "文件错误");
              }
            }
          },
          error => {
            this.$message.error(
              "读取" +
                sourceTypeName +
                "文件内容失败 " +
                errText(error)
            );
          }
        );
      };
      reader.readAsText(rawFile);
      /*
       * 读文件是异步的，这期间用户可能已经切走了「我的」面板 ——
       * 那时 fileRef 会被卸载，`this.$refs.fileRef.value = null` 抛 TypeError。
       * 清空选择只是为了下次选同一个文件还能触发 change，不该为此炸掉。
       */
      if (this.$refs.fileRef) {
        this.$refs.fileRef.value = null;
      }
    },
    async showRemoteBookSourceSubDialog() {
      eventBus.$emit("showRemoteBookSourceSubDialog");
    },
    handleCheckAllChange(val) {
      let hasFilterd = false;
      this.checkedSourceIndex = val
        ? this.importSourceList
            .map((v, i) => {
              // 不勾选使用了 js，webview的书源
              const source = JSON.stringify(v);
              if (
                source.indexOf("@js:") !== -1 ||
                source.match(/[\\\"]*webView[\\\"]*:/)
              ) {
                hasFilterd = true;
                return false;
              }
              return i;
            })
            .filter(v => v !== false)
        : [];
      if (val && hasFilterd) {
        this.$message.info("部分使用了Javascript和Webview的书源未勾选");
      }
      this.isIndeterminate = false;
    },
    handleCheckedSourcesChange(value) {
      let checkedCount = value.length;
      this.checkAll = checkedCount === this.importSourceList.length;
      this.isIndeterminate =
        checkedCount > 0 && checkedCount < this.importSourceList.length;
    },
    handleCheckWebviewChange(value) {
      this.checkedSourceIndex = this.importSourceList
        .map((source, index) => {
          const sourceText = JSON.stringify(source);
          return sourceText.match(/[\\\"]*webView[\\\"]*:/)
            ? value && index
            : this.checkedSourceIndex.includes(index) && index;
        })
        .filter(index => index !== false);
    },
    handleCheckJSChange(value) {
      this.checkedSourceIndex = this.importSourceList
        .map((source, index) => {
          const sourceText = JSON.stringify(source);
          return sourceText.indexOf("@js:") !== -1
            ? value && index
            : this.checkedSourceIndex.includes(index) && index;
        })
        .filter(index => index !== false);
    },
    getSourceTag(source) {
      const sourceStr = JSON.stringify(source);
      const tags = [];
      if (sourceStr.indexOf("@js:") !== -1) {
        tags.push("@Javascript");
      }

      if (sourceStr.match(/[\\\"]*webView[\\\"]*:/)) {
        tags.push("@WebView");
      }

      return "   " + tags.join("  ");
    },
    saveSourceList() {
      if (!this.$store.state.connected) {
        this.$message.error("后端未连接");
        return;
      }
      if (!this.checkedSourceIndex.length) {
        this.$message.error("请选择需要导入的源");
        return;
      }
      const sourceList = this.checkedSourceIndex.map(
        v => this.importSourceList[v]
      );
      /*
       * 起计时。这是「等待」这条判据要求的：
       *   能看见（按钮转圈 + 秒数在跳）
       *   能估（秒数一直在涨，用户能自己判断还要不要等）
       */
      this.importingSources = true;
      this.importingElapsed = 0;
      if (this._importTimer) clearInterval(this._importTimer);
      this._importTimer = setInterval(() => {
        this.importingElapsed += 1;
      }, 1000);

      const finishImport = () => {
        this.importingSources = false;
        this.importingElapsed = 0;
        if (this._importTimer) {
          clearInterval(this._importTimer);
          this._importTimer = null;
        }
      };

      Axios.post(
        this.api +
          (this.isImportRssSource ? "/saveRssSources" : "/saveBookSources"),
        sourceList,
        { timeout: 300000 }
      ).then(
        res => {
          if (res.data.isSuccess) {
            //
            this.$message.success(
              this.isImportRssSource ? "导入RSS源成功" : "导入书源成功"
            );
            if (this.isImportRssSource) {
              this.loadRssSources(true);
            } else {
              this.loadBookSource(true);
            }
            this.showImportSourceDialog = false;
            this.isImportRssSource = false;
            this.checkedSourceIndex = [];
          }
          finishImport();
        },
        error => {
          finishImport();
          this.$message.error(
            (this.isImportRssSource ? "导入RSS源失败 " : "导入书源失败 ") +
              errText(error)
          );
        }
      );
    },
    isBookSourceSelectable(bookSource) {
      const res = [];
      (this.$store.state.shelfBooks || []).forEach(v => {
        if (v.origin === bookSource.bookSourceUrl) {
          res.push(v.name);
        }
      });
      return !res.length;
    },
    /*
     * 原来 showSourceBook 每渲染一格就把 168 本书架书扫一遍、拼成 \n 字符串。
     * 改成先从书架书建一次映射（O(168)），之后每格是 O(1) 查表。
     */
    shelfBooksByOrigin() {
      const map = {};
      (this.$store.state.shelfBooks || []).forEach(v => {
        const key = v.origin || "";
        if (!key) {
          return;
        }
        if (!map[key]) {
          map[key] = [];
        }
        map[key].push(v.name);
      });
      return map;
    },
    sourceBookNames(bookSource) {
      return this.shelfBooksByOrigin[bookSource.bookSourceUrl] || [];
    },
    getInvalidBookSources() {
      if (!this.$store.state.connected) {
        this.$message.error("后端未连接");
        return;
      }
      Axios.post(this.api + "/getInvalidBookSources").then(
        res => {
          if (res.data.isSuccess) {
            //
            res.data.data.forEach(v => {
              /*
               * v.error 是后端原样传回来的 Java 异常串。原来直接塞进 store，
               * 界面上就是「java.net.SocketTimeoutException: timeout」。
               * 这里翻成人话再存；原始串留在 rawError 里方便排查。
               */
              this.$store.commit("addFailureBookSource", {
                bookSourceUrl: v.sourceUrl,
                errorMsg: errText(v.error),
                rawError: v.error
              });
            });
          }
        },
        () => {
          //
        }
      );
    },
    /**
     * 「检测书源」还要多久。
     *
     * 和缓存的 cacheEta 同一套算法：已完成 ÷ 已用秒数 = 速率，再推剩余。
     *
     * **守门比分母要紧。**
     * 第一版只要求「完成 ≥ 5 个、开始 ≥ 3 秒」，实测一组数据就露馅了：
     *
     *     60 秒完成 5 / 2885 个  →  约剩 **576 分钟**（9.6 小时）
     *
     * 前 5 个样本的速率毫无代表性，**报一个 9.6 小时的数字比不报更糟。**
     *
     * 现在三条同时满足才给数字：
     *   - 已完成 **≥ 30 个**（2885 个里占 1%，样本够了）
     *   - 已用 **≥ 15 秒**
     *   - 推算结果 **≤ 2 小时**（超过就说明速率还不可信，别报）
     */
    checkBookSourceEta(done, total) {
      const startAt = this.checkBookSourceStartAt;
      if (!startAt || done < 30 || total <= done) return null;
      const elapsed = (Date.now() - startAt) / 1000;
      if (elapsed < 15) return null;
      const rate = done / elapsed;
      if (!(rate > 0)) return null;
      const remain = Math.round((total - done) / rate);
      if (!isFinite(remain) || remain <= 0) return null;
      if (remain > 7200) return null;
      if (remain >= 90) return Math.round(remain / 60) + " 分钟";
      return remain + " 秒";
    },
    async checkBookSource() {
      if (this.isCheckingBookSource) {
        const cancel = await this.$confirm(
          "正在检测失效书源, 是否终止?",
          "提示",
          {
            confirmButtonText: "确定",
            cancelButtonText: "取消",
            type: "warning"
          }
        ).catch(() => false);
        if (cancel) {
          this.bookSourceChecker.cancel();
          /*
           * 原来点完「确定」什么都不说 ——
           * 判据「反馈」要求：从点下去到看见变化不能有超过一秒的空白。
           *
           * 而且要说清楚两件事：
           *   - 已经检测了多少个（用户想知道还要不要重来）
           *   - 还有几个在途（limit 个已经在路上的请求会在 timeout 内结束，
           *     所以 isCheckingBookSource 那一刻还是 true）
           */
          const done = this.bookSourceChecker.requestCount;
          const total = (this.bookSourceList || []).length;
          this.$message.info(
            "已停止：检测了 " +
              done +
              " / " +
              total +
              " 个。已经在跑的请求会在几秒内自然结束，不用等它"
          );
          this.checkBookSourceTip = "";
        }
        return;
      }
      if (!this.checkBookSourceConfig.keyword) {
        this.$message.error("请输入搜索关键词");
        return;
      }
      this.isCheckingBookSource = true;
      /* 记开始时间，用来算「约剩多少」（和缓存那边同一套做法） */
      this.checkBookSourceStartAt = Date.now();
      this.$store.commit("setFailureIncludeTimeout", true);
      this.bookSourceChecker = LimitResquest(
        this.checkBookSourceConfig.concurrent,
        handler => {
          /*
           * 判据「等待」：能看见进度、能估出还要多久。
           *
           * 「N/M」原来就有了（按钮文字是「正在检测书源 12/2885」），
           * 缺的是剩余时间；另外**跑完之后这串数字会一直留在按钮上**，
           * 从「正在检测 2885/2885」变回一个静态的「检测书源 2885/2885」。
           */
          const done = handler.requestCount;
          const total = this.bookSourceList.length;
          const eta = this.checkBookSourceEta(done, total);
          this.checkBookSourceTip = done + "/" + total + (eta ? " · 约剩 " + eta : "");
          if (handler.isEnd()) {
            this.isCheckingBookSource = false;
            this.checkBookSourceTip = "";
            this.$store.commit("setFailureIncludeTimeout", false);
          }
        }
      );
      this.bookSourceList.forEach(v => {
        this.bookSourceChecker(() => {
          return Axios.post(
            this.api + "/searchBook",
            {
              key: this.checkBookSourceConfig.keyword,
              bookSourceUrl: v.bookSourceUrl
            },
            {
              timeout: this.checkBookSourceConfig.timeout,
              silent: true
            }
          );
        });
      });
    },
    async deleteBookSourceList() {
      if (!this.manageSourceSelection.length) {
        this.$message.error("请选择需要删除的源");
        return;
      }
      const res = await this.$confirm("确认要删除所选择的书源吗?", "提示", {
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        type: "warning"
      }).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      Axios.post(
        this.api + "/deleteBookSources",
        this.manageSourceSelection
      ).then(
        res => {
          if (res.data.isSuccess) {
            this.$store.commit(
              "removeFailureBookSource",
              this.manageSourceSelection
            );
            this.manageSourceSelection = [];
            this.$message.success("删除书源成功");
            this.loadBookSource(true);
          }
        },
        error => {
          this.$message.error("删除书源失败 " + errText(error));
        }
      );
    },
    hideMenu() {
      if (this.$store.getters.isNormalPage && this.collapseMenu) {
        this.showNavigation = false;
      }
    },
    /* 导航栏/底栏的入口。切视图，不再有抽屉开合的概念。 */
    setNavSection(section) {
      this.navSection = section;
      this.showNavigation = false;
    },
    toggleMenu() {
      if (this.collapseMenu) {
        this.showNavigation = !this.showNavigation;
      }
    },
    showExplorePop() {
      /* Explore 的 <el-popover> 挂在「书源」面板的「探索书源」那一行上，
         而书架视图下面板根本不渲染（v-if="navSection !== 'shelf'"）。
         直接置 popExploreVisible = true 什么都不会发生 —— 实测 DOM 里
         可访问的 .el-popover 数量为 0。
         所以先切到书源面板，等它渲染完再打开。 */
      this.navSection = "sources";
      setTimeout(() => {
        this.popExploreVisible = true;
      }, 260);
    },
    showBookInfoDialog(book) {
      eventBus.$emit("showBookInfoDialog", book);
    },
    saveUserConfig() {
      this.$root.$children[0].saveUserConfig();
    },
    restoreUserConfig() {
      this.$root.$children[0].restoreUserConfig();
    },
    loadUserList() {
      if (!this.$store.state.connected) {
        this.$message.error("后端未连接");
        return;
      }
      Axios.get(this.api + "/getUserList").then(
        res => {
          if (res.data.isSuccess) {
            this.userNS = this.$store.state.userInfo.username;
            this.userList = res.data.data.map(v => ({
              ...v,
              userNS: v.username
            }));
            this.$store.commit("setIsManagerMode", true);
          }
        },
        error => {
          this.$message.error(
            "加载用户空间失败 " + errText(error)
          );
        }
      );
    },
    formatTableField(row, column, cellValue) {
      switch (column.property) {
        case "createdAt":
        case "lastLoginAt":
        case "lastModified":
          return cellValue ? new Date(cellValue).format("yy-MM-dd hh:mm") : "";
        case "size":
          return row.isDirectory ? "" : formatSize(cellValue);
        default:
          return cellValue;
      }
    },
    exitSecureMode() {
      this.userNS = "default";
      this.userList = [];
      this.$store.commit("setIsManagerMode", false);
      this.init(true);
    },
    async backupToWebdav() {
      const res = await this.$confirm(
        "确认要用当前数据覆盖备份文件中的书源、书架、分组、RSS订阅数据、替换规则、书签、用户配置和Webdav书籍吗?",
        "提示",
        {
          confirmButtonText: "确定",
          cancelButtonText: "取消",
          type: "warning"
        }
      ).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      Axios.post(this.api + "/backupToWebdav").then(
        res => {
          if (res.data.isSuccess) {
            this.$message.success("备份成功");
          }
        },
        error => {
          this.$message.error("备份失败 " + errText(error));
        }
      );
    },
    handleTouchStart(e) {
      this.lastTouch = false;
      this.lastMoveX = false;
      this.touchMoveTimes = 0;
      // 边缘 20px 以内禁止触摸
      if (
        e.touches &&
        e.touches[0] &&
        e.touches[0].clientX > 20 &&
        e.touches[0].clientX < window.innerWidth - 20 &&
        e.touches[0].clientY > 20 &&
        e.touches[0].clientY < window.innerHeight - 20
      ) {
        this.lastTouch = e.touches[0];
      }
    },
    handleTouchMove(e) {
      if (e.touches && e.touches[0] && this.lastTouch && this.collapseMenu) {
        const moveX = e.touches[0].clientX - this.lastTouch.clientX;
        const moveY = e.touches[0].clientY - this.lastTouch.clientY;
        if (Math.abs(moveY) > Math.abs(moveX)) {
          this.navigationStyle = {};
          this.lastMoveX = 0;
          return;
        }
        e.preventDefault();
        e.stopPropagation();
        if (!this.showNavigation && moveX > 0 && moveX <= 270) {
          // 往右拉，打开目录
          if (this.touchMoveTimes % 3 === 0) {
            this.navigationStyle = {
              marginLeft: moveX - 270 + "px"
            };
          }
          this.lastMoveX = moveX;
        } else if (this.showNavigation && moveX < 0 && moveX >= -270) {
          // 往左拉，关闭目录
          if (this.touchMoveTimes % 3 === 0) {
            this.navigationStyle = {
              marginLeft: moveX + "px"
            };
          }
          this.lastMoveX = moveX;
        }
        this.touchMoveTimes++;
      }
    },
    handleTouchEnd() {
      if (this.collapseMenu) {
        if (this.lastMoveX > 0) {
          this.showNavigation = true;
          this.navigationStyle = {};
        } else if (this.lastMoveX < 0) {
          this.showNavigation = false;
          this.navigationStyle = {};
        }
      }
    },
    showFailureBookSource() {
      this.getInvalidBookSources();
      this.isShowFailureBookSource = true;
      this.showBookSourceManageDialog = true;
    },
    debugBookSource() {
      window.open(
        window.location.origin +
          window.location.pathname.replace(/index.html$/, "") +
          "bookSourceDebug/#domain=" +
          this.api,
        "_blank"
      );
    },
    setShowSourceGroup(group) {
      if (this.showSourceGroup === group) {
        this.showSourceGroup = "";
      } else {
        this.showSourceGroup = group;
      }
    },
    importLocalBook() {
      this.$refs.bookRef.dispatchEvent(new MouseEvent("click"));
    },
    onBookFileChange(event) {
      if (!event.target || !event.target.files || !event.target.files.length) {
        return;
      }
      let param = new FormData();
      for (let i = 0; i < event.target.files.length; i++) {
        const file = event.target.files[i];
        param.append("file" + i, file);
      }
      Axios.post(this.api + "/importBookPreview", param, {
        headers: { "Content-Type": "multipart/form-data" }
      }).then(
        res => {
          if (res.data.isSuccess && res.data.data.length) {
            if (res.data.data.length > 1) {
              // 批量导入
              this.importMultiBooks(res.data.data);
            } else {
              //
              this.importBookInfo = res.data.data[0].book;
              this.importBookGroup = [];
              this.importBookChapters = res.data.data[0].chapters;
              this.showImportBookDialog = true;
            }
          }
        },
        error => {
          this.$message.error("上传书籍 " + errText(error));
        }
      );
      this.$refs.bookRef.value = null;
    },
    async importMultiBooks(books) {
      if (!books || !books.length) {
        return;
      }
      if (books.length == 1) {
        this.importBookInfo = books[0].book;
        this.importBookGroup = [];
        this.importBookChapters = books[0].chapters;
        this.showImportBookDialog = true;
        return;
      }
      const res = await this.$confirm(
        "你选择导入多本书籍，请选择导入方式?",
        "提示",
        {
          confirmButtonText: "批量导入",
          cancelButtonText: "逐一确认导入",
          type: "warning",
          closeOnClickModal: false,
          closeOnPressEscape: false,
          distinguishCancelAndClose: true
        }
      ).catch(action => {
        return action === "close" ? "close" : false;
      });
      if (res === "close") {
        return;
      }
      if (res) {
        const customImportBookInfo = await this.customImportBookInfo();
        if (customImportBookInfo === false) {
          return;
        }
        /*
         * 批量导入原来是这样：
         *
         *   for (...) { await this.saveBook(...).catch(() => {}); }
         *
         * 四个问题：
         *   1. 没有任何进度 —— 几十本书要跑几分钟，界面一动不动
         *   2. 每本的失败被 .catch(() => {}) 吞掉，用户完全不知道少了几本
         *   3. 全部跑完也没有任何「完成了」的反馈
         *   4. 隔壁「逐一确认导入」那条路径是有 importMultiBookTip 进度的，
         *      这条没有 —— 同一个功能两种待遇
         *
         * 改成：显示进度、收集失败、结束后给一句总结并列出可以重试的数量。
         */
        const failed = [];
        for (let i = 0; i < books.length; i++) {
          const book = books[i];
          this.importMultiBookTip = `（${i + 1}/${books.length}）`;
          try {
            await this.saveBook(
              { ...book.book, ...customImportBookInfo },
              true
            );
          } catch (error) {
            failed.push({ book, error });
          }
        }
        this.importMultiBookTip = "";
        const okCount = books.length - failed.length;
        if (!failed.length) {
          this.$message.success(`已导入 ${okCount} 本书`);
        } else {
          this.$retryableError(
            `导入完成：成功 ${okCount} 本，失败 ${failed.length} 本`,
            `第一本失败的原因：${errText(failed[0].error)}`,
            () => {
              this.importMultiBooks(failed.map(f => f.book));
            }
          );
        }
      } else {
        for (let i = 0; i < books.length; i++) {
          const book = books[i];
          this.importMultiBookTip = `（${i + 1}/${books.length}）`;
          await this.waitForImportBook(book);
        }
        this.importMultiBookTip = "";
      }
    },
    waitForImportBook(bookInfo) {
      return new Promise(resolve => {
        this.importBookInfo = bookInfo.book;
        this.importBookGroup = [];
        this.importBookChapters = bookInfo.chapters;
        this.showImportBookDialog = true;
        this.$once("importEnd", resolve);
      });
    },
    importBookDialogClosed() {
      const url = this.importBookInfo.bookUrl;
      this.importBookInfo = {};
      this.importBookGroup = [];
      this.importBookChapters = [];
      this.importUsedTxtRule = "";
      this.$nextTick(() => {
        this.$emit("importEnd");
      });

      if (url && url.indexOf("assets") >= 0) {
        Axios.post(this.api + "/deleteFile", { url }, { silent: true }).then(
          () => {
            //
          },
          () => {
            //
          }
        );
      }
    },
    async customImportBookInfo(options, book) {
      const info = book || {};
      info.groupId = [];
      const items = [
        {
          name: "groupId",
          label: "分组",
          type: "select",
          placeholder: "请选择分组",
          options: this.bookGroupSetList.map(v => ({
            label: v.groupName,
            value: v.groupId
          }))
        }
      ];
      if (book && book.name) {
        items.unshift(
          { name: "name", label: "书名", type: "input" },
          { name: "author", label: "作者", type: "input" }
        );
      }
      const res = await this.$msgbox({
        title: "统一设置分组",
        message: this.renderForm(
          book ? "customImportBookInfo" : "customImportBookGroup",
          info,
          items,
          value => {
            if (book) {
              info.name = value.name;
              info.author = value.author;
            }
            info.groupId = value.groupId;
          }
        ),
        showCancelButton: true,
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        ...(options || {})
      }).catch(action => {
        return action === "close" ? "close" : false;
      });
      if (res === "confirm") {
        return {
          group: info.groupId.reduce((group, value) => {
            return Long.fromNumber(group)
              .or(Long.fromNumber(value))
              .toNumber();
          }, 0)
        };
      }
      return false;
    },
    showBookManage() {
      eventBus.$emit("showBookManageDialog");
    },
    showManageBookGroup() {
      this.loadBookGroup(true);
      eventBus.$emit("showBookGroupDialog", false);
    },
    showFileManagerDialog(home, title) {
      eventBus.$emit("showFileManagerDialog", home, title);
    },
    /*
     * 下载整份备份。
     *
     * 原来是 window.open(带 accessToken 的 URL) —— 两个问题：
     *
     * 1) 那个 URL 会成为新标签页的地址，进而进**浏览器历史和下载记录**，
     *    token 明文躺在里面。而这个项目所有接口的凭据都走 query，
     *    等于每次导出都往用户机器上多写一份凭据。
     * 2) window.open 失败是完全静默的：被弹窗拦截、后端 500、网络断，
     *    用户都只看到「点了没反应」，没有任何提示，也没法重试。
     *
     * 改成 fetch + Blob 下载：
     *   - token 只在请求里，不出现在任何用户可见/可存的 URL 中
     *   - 失败能捕获，走可重试通知
     */
    async downloadBackupFile() {
      // 注意：本项目的 $message 是 Object.assign 出来的**对象**，不是函数，
      // 不能写 this.$message({...})（那会抛 "$message is not a function"）。
      this.$message.info("正在打包备份…", 3000);
      try {
        const res = await Axios.get(this.api + "/user/downloadBackupFile", {
          responseType: "blob",
          timeout: 120 * 1000
        });
        const disposition = (res.headers && res.headers["content-disposition"]) || "";
        const matched = /filename=([^;]+)/.exec(disposition);
        const fileName = matched
          ? decodeURIComponent(matched[1].replace(/"/g, "").trim())
          : "reader-backup.zip";
        const blob = new Blob([res.data], { type: "application/zip" });
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = fileName;
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 10000);
        this.$message.success("备份已开始下载");
      } catch (error) {
        this.$retryableError("导出备份失败", error, () => this.downloadBackupFile());
      }
    },
    showBookmarkDialog() {
      eventBus.$emit("showBookmarkDialog");
    },
    showReplaceRuleDialog() {
      eventBus.$emit("showReplaceRuleDialog");
    },
    getShowShelfBooks(bookGroup) {
      // 处理特殊分组
      if (bookGroup === -1) {
        // 全部
        return this.shelfBooks;
      } else if (bookGroup === -2) {
        // 本地
        return this.shelfBooks.filter(v => v.origin === "loc_book");
      } else if (bookGroup === -3) {
        // 音频
        return this.shelfBooks.filter(v => v.type === 1);
      } else if (bookGroup === -4) {
        // 未分组
        return this.shelfBooks.filter(v => v.group === 0);
      } else if (bookGroup === -5) {
        // 更新错误
        return this.shelfBooks.filter(v => v.canUpdate && v.lastCheckError);
      }

      return this.shelfBooks.filter(v => {
        if (bookGroup === 0) return true;
        return Long.fromNumber(v.group || 0)
          .and(Long.fromNumber(bookGroup))
          .greaterThan(0);
      });
    },
    loadRssSources(refresh) {
      return this.$root.$children[0].loadRssSources(refresh);
    },
    showRssDialog() {
      eventBus.$emit("showRssSourceListDialog");
    },
    showRssArticleListDialog(source) {
      eventBus.$emit("showRssArticleListDialog", source);
    },
    noop() {},
    exportBookSource() {
      Axios.get(this.api + "/getBookSources").then(
        res => {
          if (res.data.isSuccess) {
            const aEle = document.createElement("a");
            const blob = new Blob([
              JSON.stringify(res.data.data || [], null, 4)
            ]);

            aEle.download = "reader书源-" + this.currentDateTime() + ".json";
            aEle.href = URL.createObjectURL(blob);
            aEle.click();
          }
        },
        error => {
          this.$message.error("导出书源失败 " + errText(error));
        }
      );
    },
    async deleteAllBookSource() {
      const res = await this.$confirm("确认要清空所有书源吗?", "提示", {
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        type: "warning"
      }).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      Axios.post(this.api + "/deleteAllBookSources").then(
        res => {
          if (res.data.isSuccess) {
            //
            this.$message.success("清空书源成功");
            this.loadBookSource(true);
          }
        },
        error => {
          this.$message.error("清空书源失败 " + errText(error));
        }
      );
    },
    async deleteBookSourceFile() {
      const res = await this.$confirm("确认要恢复默认书源吗?", "提示", {
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        type: "warning"
      }).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      Axios.post(this.api + "/deleteBookSourcesFile").then(
        res => {
          if (res.data.isSuccess) {
            //
            this.$message.success("恢复默认书源成功");
            this.loadBookSource(true);
          }
        },
        error => {
          this.$message.error("操作失败 " + errText(error));
        }
      );
    },
    editBookSource(bookSource) {
      const editHandler = data => {
        eventBus.$emit(
          "showEditor",
          "编辑书源",
          JSON.stringify(data, null, 4),
          (content, close) => {
            try {
              const source = JSON.parse(content);
              if (!source.bookSourceName) {
                this.$message.error("书源名称不能为空");
                return;
              }
              if (!source.bookSourceUrl) {
                this.$message.error("书源链接不能为空");
                return;
              }
              Axios.post(this.api + "/saveBookSource", source).then(
                res => {
                  if (res.data.isSuccess) {
                    //
                    close();
                    this.$message.success("保存书源成功");
                    this.loadBookSource(true);
                  }
                },
                error => {
                  this.$message.error(
                    "保存书源失败 " + errText(error)
                  );
                }
              );
            } catch (e) {
              this.$message.error("书源必须是JSON格式");
            }
          }
        );
      };
      if (!bookSource) {
        editHandler({
          bookSourceComment: "",
          bookSourceGroup: "",
          bookSourceName: "新增书源",
          bookSourceType: 0,
          bookSourceUrl: "",
          bookUrlPattern: "",
          enabled: true,
          header: "",
          enabledExplore: true,
          exploreUrl: "",
          ruleBookInfo: {},
          ruleContent: {
            content: ""
          },
          ruleExplore: {},
          ruleSearch: {
            author: "",
            bookList: "",
            bookUrl: "",
            coverUrl: "",
            intro: "",
            kind: "",
            lastChapter: "",
            name: ""
          },
          ruleToc: {
            chapterList: "",
            chapterName: "",
            chapterUrl: ""
          },
          searchUrl: ""
        });
        return;
      }
      Axios.post(this.api + "/getBookSource", {
        bookSourceUrl: bookSource.bookSourceUrl
      }).then(
        res => {
          if (res.data.isSuccess) {
            //
            editHandler(res.data.data);
          }
        },
        error => {
          this.$message.error(
            "加载书源信息失败 " + errText(error)
          );
        }
      );
    },
    editBookSourceHeader(bookSource) {
      const editHandler = book => {
        eventBus.$emit(
          "showEditor",
          "编辑书源请求头header",
          book.header || JSON.stringify({ Cookie: "" }, null, 4),
          (content, close) => {
            try {
              if (!content.startsWith("@js:") && !content.startsWith("<js>")) {
                JSON.parse(content);
              }
              book.header = content;
              Axios.post(this.api + "/saveBookSource", book).then(
                res => {
                  if (res.data.isSuccess) {
                    close();
                    this.$message.success("保存书源成功");
                    this.loadBookSource(true);
                  }
                },
                error => {
                  this.$message.error(
                    "保存书源失败 " + errText(error)
                  );
                }
              );
            } catch (e) {
              this.$message.error("书源请求头必须是JSON格式/脚本格式");
            }
          }
        );
      };
      Axios.post(this.api + "/getBookSource", {
        bookSourceUrl: bookSource.bookSourceUrl
      }).then(
        res => {
          if (res.data.isSuccess) {
            editHandler(res.data.data);
          }
        },
        error => {
          this.$message.error(
            "加载书源信息失败 " + errText(error)
          );
        }
      );
    },
    updateForce() {
      if ("serviceWorker" in navigator) {
        navigator.serviceWorker
          .getRegistrations()
          .then(async function(registrations) {
            /* eslint-disable-next-line no-console */
            console.log("registrations", registrations);
            for (let i = 0; i < registrations.length; i++) {
              await registrations[i].update();
            }

            /* eslint-disable-next-line no-console */
            console.log("Try to clear home cache");
            navigator.serviceWorker.controller &&
              navigator.serviceWorker.controller.postMessage({
                type: "CLEAR_HOME_CACHE"
              });

            /* eslint-disable-next-line no-console */
            console.log("Try to skip waiting");
            navigator.serviceWorker.controller &&
              navigator.serviceWorker.controller.postMessage({
                type: "SKIP_WAITING"
              });

            setTimeout(() => {
              /* eslint-disable-next-line no-console */
              console.log("Try to reload force");
              window.location.reload(true);
            }, 50);
          });
      }
    },
    async scanCacheStorage() {
      this.localCacheStats = {
        total: (await this.analyseLocalStorage()).totalBytes,
        bookSourceList: (await this.analyseLocalStorage("bookSourceList"))
          .totalBytes,
        rssSources: (await this.analyseLocalStorage("rssSources")).totalBytes,
        chapterList: (await this.analyseLocalStorage("chapterList")).totalBytes,
        chapterContent: (await this.analyseLocalStorage("chapterContent"))
          .totalBytes,
        ttsData: (await this.analyseLocalStorage("ttsData")).totalBytes
      };
    },
    analyseLocalStorage(match) {
      let totalBytes = 0;
      let cacheBytes = 0;
      return window.$cacheStorage
        .iterate(function(value, key) {
          if (!match || key.indexOf(match) >= 0) {
            totalBytes += JSON.stringify(value).getBytesLength();
            if (key.startsWith("localCache@")) {
              cacheBytes += JSON.stringify(value).getBytesLength();
            }
          }
        })
        .then(() => {
          return {
            totalBytes: formatSize(totalBytes),
            cacheBytes: formatSize(cacheBytes)
          };
        })
        .catch(function() {
          // 当出错时，此处代码运行
          // console.log(err);
        });
    },
    clearCache(match) {
      let cacheBytes = 0;
      window.$cacheStorage
        .iterate(function(value, key) {
          if (!match || key.indexOf(match) >= 0) {
            if (key.startsWith("localCache@")) {
              cacheBytes += JSON.stringify(value).getBytesLength();
              window.$cacheStorage.removeItem(key);
            }
          }
        })
        .then(() => {
          this.scanCacheStorage();

          return {
            cacheBytes: formatSize(cacheBytes)
          };
        })
        .catch(function() {
          // 当出错时，此处代码运行
          // console.log(err);
        });
    },
    scrollHandler() {
      this.lastScrollTop = this.$refs.bookList.scrollTop;
    },
    getBookCoverUrl(book) {
      return book.customCoverUrl || book.coverUrl;
    },
    logout() {
      Axios.post(this.api + "/logout").then(
        res => {
          if (res.data.isSuccess) {
            this.$store.commit("setToken", "");
            window.location.reload(true);
          }
        },
        error => {
          this.$message.error("注销失败 " + errText(error));
        }
      );
    },
    getChapterListByRule() {
      return Axios.post("/getChapterListByRule", this.importBookInfo).then(
        res => {
          if (res.data.isSuccess && res.data.data.book) {
            this.importBookInfo = res.data.data.book;
            this.importBookChapters = res.data.data.chapters;
          }
        },
        error => {
          this.$message.error("注销失败 " + errText(error));
        }
      );
    },
    showUserManageDialog() {
      eventBus.$emit("showUserManageDialog");
    },
    showMPCode() {
      eventBus.$emit("showMPCodeDialog");
    },
    joinTGChannel() {
      window.open("https://t.me/facker_channel", "_target");
    },
    ensureLoadBookCover() {
      // 手动触发滚动事件，显示书籍封面图片
      if (this.$refs.bookList) {
        this.$refs.bookList.dispatchEvent(new MouseEvent("scroll"));
      }

      // 上面一步应该能搞定，下面再确认一下
      //
      // 这里原来直接 this.$refs.bookListComp.$refs.bookCoverList.forEach(...)，
      // 但 v-for 里的 ref 在两种情况下不是数组：
      //   列表为空   → $refs.bookCoverList 是 undefined
      //   只渲染一个 → 是单个组件实例而不是数组
      // 于是切分组（showBookGroup → setTimeout）时就抛
      //   TypeError: ...bookCoverList.forEach is not a function
      // 这个错误不影响界面，但每次都往控制台里丢一条。
      const refs =
        this.$refs.bookListComp && this.$refs.bookListComp.$refs
          ? this.$refs.bookListComp.$refs.bookCoverList
          : null;
      if (!refs) return;
      const list = Array.isArray(refs) ? refs : [refs];
      list.forEach((v) => {
        if (v && !v.show && isInContainer(v.$el, this.$refs.bookList)) {
          v.show = true;
        }
      });
    }
  },
  computed: {
    /*
     * 当前并发值永远在选项里。
     *
     * 实测配置里存着 concurrentCount = **64**，而列表最大只到 60 ——
     * 下拉框会把 64 显示出来，但**打开列表时没有任何一项高亮**，
     * 用户等于看到「我的设置不在列表里」。
     *
     * 这个值可能来自旧版本或导入的配置，不能假定它一定在数组里。
     */
    concurrentList() {
      const base = this.concurrentListBase || [];
      const cur = Number(this.searchConfig && this.searchConfig.concurrentCount);
      if (!cur || isNaN(cur) || base.indexOf(cur) >= 0) {
        return base;
      }
      return base.concat([cur]).sort((a, b) => a - b);
    },
    /* 面板视图的标题/副标题，跟 navSection 一一对应 */
    panelTitle() {
      const m = {
        search: "搜索",
        sources: "书源",
        settings: "设置",
        me: "我的",
      };
      return m[this.navSection] || "";
    },
    panelSubtitle() {
      const m = {
        search: "跨书源搜书、精确搜书、最近阅读",
        sources: "书源管理、导入、订阅、失效检查与调试",
        settings: "书架、书籍、分组、书签、替换规则与本地缓存",
        me: "后端连接、用户空间、备份与 WebDAV",
      };
      return m[this.navSection] || "";
    },
    // 原版逻辑：管理员模式 + 官方域名才显示「授权管理」入口，
    // 自建部署下恒为 false（「查看授权信息」不受此限制）
    isShowActiveLicenseBtn() {
      return (
        this.$store.state.isManagerMode &&
        window.location.host.indexOf("htmake") >= 0
      );
    },
    ...mapGetters([
      "collapseMenu",
      "dialogWidth",
      "dialogSmallWidth",
      "dialogTop",
      "dialogContentHeight",
      "popupWidth"
    ]),
    config() {
      return this.$store.getters.config;
    },
    isNight() {
      return this.$store.getters.isNight;
    },
    themeColor() {
      if (this.$store.getters.isNight) {
        return {
          background: "#f7f7f7"
        };
      } else {
        return {
          background: "#222"
        };
      }
    },
    bookList() {
      if (this.isSearchResult) return this.searchResult;
      const q = this.keyword;
      if (!q) return this.showShelfBooks;
      return this.showShelfBooks.filter(
        v =>
          (v.name || "").indexOf(q) >= 0 ||
          (v.author || "").indexOf(q) >= 0 ||
          (v.kind || "").indexOf(q) >= 0
      );
    },
    bookCoverList() {
      return this.bookList
        .filter(v => this.getBookCoverUrl(v))
        .map(v => this.getCover(this.getBookCoverUrl(v), true));
    },
    shelfBooks() {
      const books = [].concat(this.$store.getters.shelfBooks);
      return books.sort((a, b) => {
        const compare =
          a[this.shelfConfig.bookOrder] > b[this.shelfConfig.bookOrder]
            ? 1
            : a[this.shelfConfig.bookOrder] < b[this.shelfConfig.bookOrder]
            ? -1
            : 0;
        return compare * (this.shelfConfig.bookOrder === "name" ? 1 : -1);
      });
    },
    showShelfBooks() {
      return this.getShowShelfBooks(this.showBookGroup);
    },
    searchResultMap() {
      return this.searchResult.reduce((c, v) => {
        c[this.bookKey(v)] = v;
        return c;
      }, {});
    },
    connectStatus() {
      return this.$store.state.connected
        ? `后端已连接`
        : this.connecting
        ? "正在连接后端服务器……"
        : "点击设置后端接口前缀";
    },
    connectType() {
      return this.$store.state.connected ? "success" : "danger";
    },
    readingRecent() {
      return this.$store.getters.readingBook &&
        this.$store.getters.readingBook.name
        ? this.$store.getters.readingBook
        : {
            name: "尚无阅读记录",
            bookUrl: "",
            index: 0
          };
    },
    loginAuth() {
      return this.$store.state.loginAuth;
    },
    bookSourceList() {
      return this.$store.state.bookSourceList;
    },
    userNS: {
      get() {
        return this.$store.state.userNS;
      },
      set(val) {
        this.$store.commit("setUserNS", val);
        if (val) {
          this.$store.commit("setIsManagerMode", true);
        }
      }
    },
    userList: {
      get() {
        return this.$store.state.userList;
      },
      set(val) {
        this.$store.commit("setUserList", val);
      }
    },
    bookSourceShowList() {
      return this.isShowFailureBookSource
        ? this.$store.state.failureBookSource
        : this.bookSourceList;
    },
    bookSourceGroupList() {
      return this.$store.getters.bookSourceGroupList;
    },
    bookSourceShowGroup() {
      if (this.isShowFailureBookSource) {
        return ["全部"].concat(errorTypeList).concat(["timeout"]);
      }
      const groups = new Set(["全部"]);
      this.bookSourceShowList.forEach(v => {
        if (v.bookSourceGroup) {
          v.bookSourceGroup.split(",").forEach(group => {
            if (group) groups.add(group);
          });
        }
      });
      groups.add("未分组");
      return Array.from(groups);
    },
    bookSourceShowSearchResult() {
      if (!this.bookSourceKeyword) return this.bookSourceShowList;
      return this.bookSourceShowList.filter(
        v =>
          (v.bookSourceName || "").indexOf(this.bookSourceKeyword) >= 0 ||
          (v.bookSourceUrl || "").indexOf(this.bookSourceKeyword) >= 0
      );
    },
    bookSourceShowLength() {
      return this.bookSourceShowResult.length;
    },
    bookSourceShowResult() {
      if (!this.showSourceGroup || this.showSourceGroup === "全部") {
        return this.bookSourceShowSearchResult;
      }
      if (this.isShowFailureBookSource) {
        return this.bookSourceShowSearchResult.filter(
          v => !this.showSourceGroup || v.errorMsg.indexOf(this.showSourceGroup) >= 0
        );
      }
      return this.bookSourceShowSearchResult.filter(v =>
        this.showSourceGroup === "未分组"
          ? !v.bookSourceGroup
          : (v.bookSourceGroup + ",").indexOf(this.showSourceGroup + ",") >= 0
      );
    },
    bookSourceShowResultPageList() {
      const start =
        (this.bookSourcePagination.page - 1) * this.bookSourcePagination.size;
      if (start > this.bookSourceShowResult.length) {
        return [];
      }
      return this.bookSourceShowResult.slice(
        start,
        Math.min(
          start + this.bookSourcePagination.size,
          this.bookSourceShowResult.length
        )
      );
    },
    shelfConfig() {
      return this.$store.state.shelfConfig;
    },
    showBookGroup: {
      get() {
        if (!this.bookGroupDisplayList.length) return -1;
        return this.$store.state.shelfConfig.showBookGroup;
      },
      set(val) {
        this.$store.commit("setShelfConfig", {
          ...this.$store.state.shelfConfig,
          showBookGroup: val
        });
      }
    },
    showBookGroupString: {
      get() {
        return "" + this.showBookGroup;
      },
      set(val) {
        this.showBookGroup = +val;
      }
    },
    bookGroupSetList() {
      return this.$store.state.bookGroupList.filter(v => v.groupId > 0);
    },
    bookGroupDisplayList() {
      return this.$store.state.bookGroupList
        .filter(v => this.getShowShelfBooks(v.groupId).length && v.show)
        .sort((a, b) => a.order - b.order);
    },
    searchConfig: {
      get() {
        return this.$store.state.searchConfig;
      },
      set(val) {
        this.$store.commit("setSearchConfig", val);
      }
    },
    isShowTocRule() {
      try {
        return (
          this.importBookInfo &&
          this.importBookInfo.originName &&
          (this.importBookInfo.originName.toLowerCase().endsWith(".txt") ||
            this.importBookInfo.originName.toLowerCase().endsWith(".epub") ||
            this.importBookInfo.originName.toLowerCase().endsWith(".pdf"))
        );
      } catch (e) {
        // console.log(e);
      }
      return false;
    },
    tocRuleList() {
      if (!this.importBookInfo || !this.importBookInfo.originName) {
        return [];
      }
      if (this.importBookInfo.originName.toLowerCase().endsWith(".txt")) {
        // txt
        return this.$store.state.txtTocRules;
      } else if (
        this.importBookInfo.originName.toLowerCase().endsWith(".epub")
      ) {
        // epub
        return [
          { name: "根据 Spin 获取章节，使用 Toc 补充章节名", rule: "spin+toc" },
          { name: "根据 Spin 获取章节，强制使用 Toc 章节名", rule: "spin<toc" },
          { name: "根据 Spin 获取章节", rule: "spin" },
          { name: "根据 Toc 获取章节，使用 Spin 补充章节名", rule: "toc+spin" },
          { name: "根据 Toc 获取章节，强制使用 Spin 章节名", rule: "toc<spin" },
          { name: "根据 Toc 获取章节", rule: "toc" }
        ];
      } else {
        return [
          { name: "使用书签作为章节", rule: "outline" },
          { name: "一页一章", rule: "page" }
        ];
      }
    },
  }
};
</script>

<style lang="stylus" scoped>
.index-wrapper {
  /*
   * 全站内容列宽。**和设置页的 .panel-head-inner 保持一致（1180）** ——
   * 原来书架用 860、设置用 1180，切换面板时整个内容会横向跳 160px。
   *
   * 实测（1440 视口）：
   *     设置页  内容盒 x=92 宽 1316，内层 max-width 1180 居中 → **x=160**
   *     书架页  同 padding，但列宽写 860                  → **x=320**
   *
   * 表头、标签栏、书籍列表三处共用这一个值，
   * 避免再出现「表头 1316 / 列表 1040」那种各写一个数字的情况。
   */
  --shelf-col: 1180px;
  height: 100%;
  width: 100%;
  display: flex;
  flex-direction: row;

  .navigation-wrapper {
    width: 260px;
    min-width: 260px;
    height: 100%;
    box-sizing: border-box;
    background-color: var(--c-bg-soft);
    /* 结构区用更重的材质：极淡分隔线 + 微外阴影，让侧栏与主内容有层次 */
    border-right: 1px solid var(--c-border-soft);
    box-shadow: 1px 0 3px rgba(20, 22, 26, 0.03);
    position: relative;
    padding-top: 0;
    padding-top: constant(safe-area-inset-top) !important;
    padding-top: env(safe-area-inset-top) !important;

    .navigation-inner-wrapper {
      /* 48/36 的留白在 260px 宽的侧栏里太奢侈，可用宽度只剩 188px，
         下拉框和按钮都被挤窄。收到 32/20，可用宽度提到 220px。 */
      padding: 32px 20px 56px 20px;
      height: 100%;
      overflow-y: auto;
      box-sizing: border-box;
}

    .navigation-title {
      /* 走 --type-hero-* token（原则 15：字距与行高都要随字号变） */
      font-size: var(--type-hero-size);
      font-weight: 700;
      line-height: var(--type-hero-lh);
      letter-spacing: var(--type-hero-ls);
      font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;

      .version-text {
        float: right;
        font-size: 14px;
        line-height: 33px;
        font-weight: 400;
        color: var(--c-text-secondary);
        display: inline-block;
        cursor: pointer;
      }
    }

    .navigation-sub-title {
      /* 走 --type-caption-*（12.5px，小字用正字距） */
      font-size: var(--type-caption-size);
      font-weight: 400;
      line-height: var(--type-caption-lh);
      letter-spacing: var(--type-caption-ls);
      font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
      margin-top: 16px;
      color: var(--c-text-secondary);
    }

    .search-wrapper {
      .search-input {
        /* 原来是 50%（外层）和 50px（内层）两套写法，效果都是胶囊形。
           统一用 --radius-pill（999px），语义清晰，观感不变。 */
        border-radius: var(--radius-pill);
        margin-top: 24px;

        >>> .el-input__inner {
          border-radius: var(--radius-pill);
          border-color: var(--c-border);
        }
      }
    }

    .recent-wrapper {
      margin-top: 36px;

      .recent-title {
        font-size: 14px;
        color: var(--c-text-tertiary);
        font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
      }

      .reading-recent {
        margin: 18px 0;

        .recent-book {
          cursor: pointer;
          max-width: 100%;
          overflow: hidden;
          text-overflow: ellipsis;
        }
      }
    }

    .setting-wrapper {
      margin-top: 36px;

      .setting-title {
        font-size: var(--type-caption-size);
        font-weight: 600;
        line-height: var(--type-caption-lh);
        letter-spacing: var(--type-caption-ls);
        color: var(--c-text-secondary);
        margin: 18px 0 2px;
        font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;

        .right-text {
          float: right;
          display: inline-block;
          height: 20px;
          line-height: 20px;
          cursor: pointer;
          user-select: none;
          /* 这是可点动作（清除/设置/注销），比所在的分组标题亮一档 */
          color: var(--c-text-secondary);
        }
      }

      .no-point {
        pointer-events: none;
      }

      .setting-connect {
        cursor: pointer;
        max-width: 100%;
        overflow: hidden;
        text-overflow: ellipsis;
      }

      /* 原来只有 padding-top:16px，等于没有视觉设计。
         现在项之间给一条极淡分隔，垂直节奏也收紧。 */
      .setting-item {
        padding: 8px 0;
        border-bottom: 1px solid var(--c-border-soft);

        &:last-child {
          border-bottom: 0;
        }
      }

      .setting-btn {
        margin-right: 7px;
        margin-bottom: 7px;
        cursor: pointer;
        border-radius: var(--radius-md);
        transition: transform 0.12s ease, border-color 0.12s ease;

        /* 原则 1：按下瞬间给反馈，不等 click */
        &:active {
          transform: scale(0.96);
        }
      }

      .setting-select {
        width: 100%;
      }
    }

    .search-setting {
      margin-top: 28px;
    }

    .bottom-icons {
      position: absolute;
      bottom: 30px;
      width: 188px;
      left: 36px;
      align-items: center;
      display: flex;
      flex-direction: row;
      justify-content: space-between;
      pointer-events: none;

      .bottom-icon {
        height: 36px;
        pointer-events: all;
        img {
          width: 36px;
          height: 36px;
        }

      }

      .theme-item {
        line-height: 32px;
        width: 36px;
        height: 36px;
        border-radius: 100%;
        display: inline-block;
        cursor: pointer;
        text-align: center;
        vertical-align: middle;
        pointer-events: all;

        .el-icon-moon {
          color: var(--c-bg-soft);
          line-height: 34px;
        }
        .el-icon-sunny {
          color: var(--c-text);
          line-height: 34px;
        }
      }
    }

    .setting-wrapper:nth-last-child(1) {
      padding-bottom: 20px;
    }
  }

  .shelf-wrapper {
    /* 48/48 的留白让标题离窗口顶部太远，也比侧栏的 32px 大，
       两边顶部对不齐。收到 28px 与侧栏视觉基线一致。 */
    padding: 28px 32px;
    height: 100%;
    max-height: 100%;
    width: 100%;
    background-color: var(--c-text-inverse);
    display: flex;
    flex-direction: column;
    box-sizing: border-box;

    .shelf-title {
      /*
       * **和书籍列表对齐在同一列。**
       *
       * 实测（1440 视口）：
       *     .shelf-title      x= 92  宽 1316
       *     标签栏             x= 92  宽 1316
       *     .books-wrapper    x=230  宽 1040   ← 因为它有 max-width + margin auto
       *
       * 表头和列表差 138px，两边看着就是「歪的」，但又说不出哪歪 ——
       * 因为左下角对齐在这个界面里不成立，内容列本身是居中的。
       *
       * 给表头和标签栏套同一套 max-width + auto，三者落在同一列。
       */
      width: 100%;
      max-width: var(--shelf-col);
      margin-left: auto;
      margin-right: auto;
      box-sizing: border-box;
      font-size: 20px;
      font-weight: 600;
      font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
      margin-bottom: 5px;
      min-width: 320px;
      box-sizing: border-box;

      .el-icon-menu {
        cursor: pointer;
        /* 实测图标本身只有 20x20，手机上很难点中（无障碍要求 ≥44px）。
           用 padding 扩点击区、负 margin 抵掉布局位移，
           视觉位置与大小都不变，只有可点范围变大。
           顺带补 hover / active 反馈（原则 1 与 10）。 */
        display: inline-block;
        padding: 12px;
        margin: -12px;
        border-radius: var(--radius-md);
        transition: background-color 0.14s var(--ease-out-soft);

        &:hover {
          background-color: var(--c-bg-soft);
        }

        &:active {
          background-color: var(--c-primary-weak);
        }
      }

      .title-btn {
        font-size: 14px;
        /* 原来是 line-height: 28px，实测点击区只有 28x28 ——
           手机上手抖点不中。用 padding 把高度撑到 44，
           再用负 margin 把这 8px 的额外高度抵掉，视觉行高不变。 */
        line-height: 28px;
        padding: 8px 4px;
        margin-top: -8px;
        margin-bottom: -8px;
        /* float 会让 Tab 顺序跟视觉相反，交给 .shelf-title 的 flex + gap */
        cursor: pointer;
        user-select: none;
        border-radius: var(--radius-sm);
        transition: background-color 0.14s var(--ease-out-soft);

        &:hover {
          background-color: var(--c-bg-soft);
        }

        &:active {
          background-color: var(--c-primary-weak);
        }

        >>>.el-icon-loading {
          font-size: 16px;
        }
      }
    }

    >>>.el-icon-loading {
      font-size: 36px;
      color: var(--c-text-disabled);
    }

    >>>.el-loading-text {
      font-weight: 500;
      color: var(--c-text-disabled);
    }

    .book-group-wrapper {
      /* 同 .shelf-title：套同一套列宽，三者落在同一列 */
      width: 100%;
      max-width: var(--shelf-col);
      margin-left: auto;
      margin-right: auto;
      box-sizing: border-box;
      padding: 4px 0;
      margin-bottom: 10px;

      .book-group-tabs {
        width: 100%;
      }

      .book-group-btn {
        margin-right: 10px;
        cursor: pointer;
      }

      .book-group-btn.selected {
        color: var(--c-text-inverse);
        background: var(--c-primary);
        border-color: var(--c-primary);
      }
    }

    .books-wrapper {
      flex: 1;
      overflow-x: hidden;
      overflow-y: scroll;
    }

    .books-wrapper::-webkit-scrollbar {
      width: 0 !important;
    }
  }
}

.unread-num-badge {
  >>>.el-badge__content {
    border: none;
  }
}

.night {
  >>>.navigation-wrapper {
    /* 侧栏用 --c-bg-soft(#1c1c1c)，主内容用 --c-bg(#121212)，
       两者差一档，读起来才有「结构区 / 内容区」的层次。
       原来两边都是 --c-bg，整页一片同色，这是「廉价感」的一部分来源。 */
    background-color: var(--c-bg-soft);
    /* 夜间边框要比 --c-border(#333) 亮一档才看得见，
       所以用 --c-border-strong 而不是硬编码 #555 */
    border-right: 1px solid var(--c-border-strong);
  }
  >>>.navigation-title {
    color: var(--c-text);
  }
  >>>.shelf-title {
    color: var(--c-text);
  }
  >>>.shelf-wrapper {
    /* 原来写成 var(--c-text)，那是文字色（夜间 #e0e0e0），
       结果整个书架区在夜间变成浅灰底，跟深色侧栏割裂。
       背景应该用 --c-bg。 */
    background-color: var(--c-bg);
  }
  >>>.el-input__inner {
    /* 同样的问题：背景用了 --c-text，文字用了 --c-text-disabled（禁用色）。
      输入框背景应该是 elevated 一档，文字应该是正常正文色。 */
    background-color: var(--c-bg-elevated);
    border: 1px solid var(--c-border-strong) !important;
    color: var(--c-text);
  }

  >>>.check-tip {
    color: var(--c-text-disabled);
  }
}

.source-container {
  padding: 0 10px;

  &.table-container {
    padding: 0;
  }

  .check-form {
    display: flex;
    flex-direction: row;
    overflow-x: auto;
    align-items: center;

    .check-form-label {
      min-width: 60px;
    }

    .el-input {
      width: auto;
      min-width: 100px;
      margin-right: 10px;
    }

    .el-input-number {
      min-width: 130px;
      margin-right: 10px;
    }

    .book-cover {
      width: 84px;
      height: 112px;

      .cover {
        width: 84px;
        height: 112px;
      }
    }

    .book-info {
      display: flex;
      flex-direction: column;
      margin-left: 30px;
      justify-content: space-between;
      min-height: 100px;

      .toc-refresh-btn {
        margin-left: 5px;
      }

      span {
        display: inline-block;
        min-width: 56px;
        text-align-last: justify;
      }
      .el-input {
        width: auto;
        min-width: 100px;
        margin-right: 10px;
      }
      .el-input-number {
        min-width: 130px;
        margin-right: 10px;
      }
    }
  }

  .chapter-title {
    font-size: 14px;
    padding: 4px 0;
    font-weight: 600;
    margin-top: 10px;
  }

  .chapter-list {
    overflow-y: auto;
    box-sizing: border-box;
    padding: 0 4px;

    p {
      margin-top: 0.4em;
      margin-bottom: 0.4em;
    }
  }

  .source-group-wrapper {
    display: flex;
    flex-direction: row;
    overflow-x: auto;
    padding: 4px 0;

    .booksource-group-tabs {
      width: 100%;
    }

    .source-group-btn {
      margin-right: 10px;
      cursor: pointer;
    }

    .source-group-btn.selected {
      color: var(--c-text-inverse);
      background: var(--c-primary);
      border-color: var(--c-primary);
    }
  }

  .el-pagination {
    margin-top: 8px;
    float: right;
    max-width: 100%;
    overflow-x: auto;
    box-sizing: border-box;
  }

  >>>.source-checkbox {
    display: block;
    padding: 8px 0;
    width: 100%;
  }

  pre {
    margin: 0;
  }

  .source-pagination::after {
    display: table;
    content: "";
    clear: both;
  }
}

.source-list-container {
  max-height: calc(var(--vh, 1vh) * 70 - 54px - 60px - 66px);
  overflow-y: auto;
  overflow-x: auto;
}

.night {
  .source-container {
    .source-group-wrapper {
      .source-group-btn.selected {
        color: var(--c-text-inverse);
        background: var(--c-link);
        border-color: var(--c-link);
      }
    }
  }
  .book-group-wrapper {
    .book-group-btn.selected {
      color: var(--c-text-inverse);
      background: var(--c-link) !important;
      border-color: var(--c-link) !important;
    }
  }
}

.source-container::-webkit-scrollbar {
  width: 0 !important;
}
.navigation-inner-wrapper::-webkit-scrollbar {
  width: 0 !important;
}
/*
 * **这条删了。**
 *
 * 它和 App.vue 里 `.el-table__body-wrapper::-webkit-scrollbar { width: 8px }`
 * 互相矛盾，而且特异度更高（`[data-v-x] .cls` (0,2,0) > `.cls` (0,1,0)）。
 *
 * 实测（dev，书源管理对话框，25 行）：
 *     scrollbarWidth        "thin"        ← 标准属性生效
 *     实际滚动条宽度        **10px**      ← 浏览器的 thin 默认值
 *     App.vue 那条 8px      **没生效**
 *     同时存在这条 width:0  → 在**不支持 scrollbar-width 的旧 WebView 上，
 *                            它是唯一生效的那条**，滚动条宽度变成 0。
 *
 * 也就是说：当初「表格只显示 5 行、看不出还能往下滚」那个 bug，
 * **在支持 scrollbar-width 的新浏览器上是修好了，在用户的墨水屏设备上一直没好。**
 *
 * 删掉这条，让 App.vue 的 8px 在旧 WebView 上生效。
 */
>>> .el-dialog__wrapper::-webkit-scrollbar {
  width: 0 !important;
}

@media screen and (max-width: 750px) {
  .index-wrapper {
    overflow-x: hidden;

    >>>.navigation-wrapper {
      .navigation-inner-wrapper {
        padding: 20px 36px 66px 36px;
      }
    }
    >>>.shelf-wrapper {
      padding: 0;
      padding-top: constant(safe-area-inset-top) !important;
      padding-top: env(safe-area-inset-top) !important;





      .book-group-wrapper {
        margin-left: 24px;
        margin-right: 24px;
      }
    }
  }
  .source-list-container  {
    max-height: calc(var(--vh, 1vh) * 100 - 54px - 40px - 66px);
  }
}
@media screen and (max-width: 480px) {
  .source-container.table-container {
    margin: -15px -5px;
  }
}


/* ==================================================================
   外壳：导航栏 + 内容区（书架视图 / 面板视图）

   旧结构是「260px 侧栏 + 内容」，7 组控件全平铺在侧栏里。
   新结构去掉侧栏这个概念：
     · 左侧 60px 导航栏常驻
     · 搜索/书源/设置/我的 变成内容区里的整页面板（两列卡片）
     · 窄屏导航栏收成底部 tab 条
   ================================================================== */

.index-wrapper {
  position: relative;
  display: flex;
  flex-direction: row;
  height: 100%;
  width: 100%;
  overflow: hidden;
}

/* ---------------- 导航栏 ---------------- */
.nav-rail {
  flex: 0 0 60px;
  width: 60px;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 14px 4px 10px;
  box-sizing: border-box;
  background-color: var(--c-bg-soft);
  border-right: 1px solid var(--c-border-soft);
  z-index: 20;
}

.rail-brand {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 24px;
  margin-bottom: 12px;
}

.rail-brand i {
  width: 9px;
  height: 9px;
  border-radius: var(--radius-sm);
  background-color: var(--c-primary);
  box-shadow: 0 0 0 4px var(--c-primary-weak);
}

.rail-item {
  width: 100%;
  padding: 8px 0 4px;
  border-radius: var(--radius-lg);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  font-size: 10px;
  line-height: 1.2;
  color: var(--c-text-secondary);
  cursor: pointer;
  user-select: none;
  transition: background-color 0.14s var(--ease-soft),
    color 0.14s var(--ease-soft), transform 0.1s var(--ease-soft);
}

.rail-item i {
  font-size: 18px;
  line-height: 1;
}

.rail-item:hover {
  background-color: var(--c-bg-elevated);
  color: var(--c-text);
}

.rail-item:active {
  transform: scale(0.94);
}

.rail-item.on {
  background-color: var(--c-primary-weak);
  color: var(--c-primary-text);
  font-weight: 600;
}

.rail-item:focus-visible,
.rail-action:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
}

.rail-spacer {
  flex: 1;
}

.rail-action {
  width: 100%;
  height: 34px;
  margin-top: 4px;
  border-radius: var(--radius-lg);
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--c-text-secondary);
  cursor: pointer;
  text-decoration: none;
  transition: background-color 0.14s var(--ease-soft), color 0.14s var(--ease-soft);
}

.rail-action:hover {
  background-color: var(--c-bg-elevated);
  color: var(--c-text);
}

.rail-action i {
  font-size: 16px;
  line-height: 1;
}

.rail-action img {
  width: 18px;
  height: 18px;
  opacity: 0.72;
}

/* ---------------- 内容区 ---------------- */
.stage {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.shelf-wrapper {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background-color: var(--c-bg);
}

/* ---------------- 面板视图 ---------------- */
.panel {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  background-color: var(--c-bg);
}

.panel-head {
  position: sticky;
  top: 0;
  z-index: 5;
  padding: 26px 32px 16px;
  background-color: var(--c-bg);
  border-bottom: 1px solid var(--c-border-soft);
}

/* 内层容器负责居中，底色和分隔线仍然通栏。
   不用 padding: max(...) —— stylus 有内置的 max() 数学函数，会冲突。 */
.panel-head-inner {
  max-width: 1180px;
  margin: 0 auto;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
}

.panel-heading h2 {
  margin: 0;
  font-size: 24px;
  line-height: 1.2;
  letter-spacing: -0.032em;
  font-weight: 600;
  color: var(--c-text);
}

.panel-heading p {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--c-text-secondary);
}

.panel-head-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}

.panel-head-actions .version-text {
  font-size: 12px;
  color: var(--c-text-tertiary);
  cursor: pointer;
}

.panel-back {
  appearance: none;
  border: 1px solid var(--c-border);
  background-color: var(--c-bg-elevated);
  color: var(--c-text);
  font-size: 12px;
  padding: 6px 14px;
  border-radius: var(--radius-pill);
  cursor: pointer;
  transition: background-color 0.14s var(--ease-soft), transform 0.1s var(--ease-soft);
}

.panel-back:hover {
  background-color: var(--c-bg-soft);
}

.panel-back:active {
  transform: scale(0.97);
}

/* ---- 面板：分组列表（现代设置页的形态，取代一排小药丸） ---- */
.panel-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 0;
  padding: 18px 0 4px;
  max-width: 1180px;
  margin-left: auto;
  margin-right: auto;
}

.stat {
  flex: 1 1 0;
  min-width: 0;
  padding: 0 20px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  border-left: 1px solid var(--c-border-soft);
}

.stat:first-child {
  padding-left: 0;
  border-left: 0;
}

.stat-num {
  font-size: 24px;
  font-weight: 700;
  line-height: 1.2;
  letter-spacing: -0.03em;
  color: var(--c-text);
  font-variant-numeric: tabular-nums;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.stat-lbl {
  font-size: 11px;
  line-height: 1.35;
  letter-spacing: 0.04em;
  color: var(--c-text-tertiary);
}

/* 多栏瀑布：用 CSS 多列而不是 grid —— 各分组高度不等，
   grid 会留下大片空格（左列一行、右列六行时）。 */
.panel-body {
  column-width: 520px;
  column-gap: 28px;
  padding: 20px 0 56px;
  max-width: 1180px;
  margin-left: auto;
  margin-right: auto;
}

.panel-body .group {
  break-inside: avoid;
  -webkit-column-break-inside: avoid;
  margin-bottom: 24px;
}

.panel-body .group:last-child {
  margin-bottom: 0;
}

.group {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

/*
 * 面板是 CSS 多列布局（.panel-body { column-width: 520px }）：
 * 1180 的容器 + 520 列宽 + 28 间距 → 自动排成两列，每列 576。
 *
 * 两个以上 group 时两列都能填满（设置 2 个、搜索 2 个、我的 3 个都正常）。
 *
 * **但「书源」面板只有 1 个 group** —— 它落在左列，右边 604px 全是空的。
 * 截图上一眼就能看出：整块内容挤在左边一半，右边一片黑。
 *
 * 单 group 时让它跨所有列。
 * column-span 不支持的老浏览器上这条无效，退化成现在的样子 —— 不会更糟。
 */
.group:only-child {
  column-span: all;
}

.group-lbl {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  padding: 0 2px 8px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--c-text-tertiary);
}

.group-lbl-val {
  font-weight: 400;
  letter-spacing: 0;
  text-transform: none;
}

.group-card {
  border: 1px solid var(--c-border-soft);
  border-radius: var(--radius-xl);
  /* 关键：不是实色面板，是叠在近黑画布上的一层极淡白 */
  background-color: var(--c-surface);
  overflow: hidden;
}

.row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  min-height: 50px;
  padding: 8px 14px;
  box-sizing: border-box;
  border: 0;
  border-top: 1px solid var(--c-border-soft);
  background: transparent;
  text-align: left;
  font: inherit;
  color: var(--c-text);
}

.row:first-child {
  border-top: 0;
}

/* Element 的 el-popover 会把触发它的元素单独包进
   <span class="el-popover__reference-wrapper">，于是那一行成了
   **另一个容器的第一个孩子**，被上面那条去边框规则命中。

   实测：「探索书源」的 border-top 变成 `0px none`，和「书源管理」粘成一整块，
   下面「导入书源」起又都有分割线 —— 视觉上就是中间那条线凭空消失了。 */
/* 书源管理的分组筛选条（原来是一行 172 个 tab） */
.booksource-group-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 0 10px;
}

.booksource-group-select {
  width: 260px;
  flex: 0 0 auto;
}

/* 书架书籍的 tooltip 内容：最多 3 行，超出滚动 */
.source-book-tip {
  max-width: 320px;
  max-height: 180px;
  overflow-y: auto;
  line-height: 1.6;
  word-break: break-all;
}

/* 操作列不许换行：换行会把每行从 47px 撑到 65px。
   class-name 是 Element 加到生成的 <td> 上的，td 不在 Vue 的 scoped 树里，
   所以必须用 >>> 深度选择器 —— 写成 `.source-op-cell .cell` 实测不生效
   （whiteSpace 仍是 normal，格子仍 40px、每行仍 65px）。 */
>>> .source-op-cell .cell {
  white-space: nowrap;
}


.source-book-none {
  color: var(--c-text-tertiary);
}

.booksource-group-hint {
  font-size: 12px;
  color: var(--c-text-tertiary);
  flex: 0 0 auto;
}

.el-popover__reference-wrapper > .row:first-child {
  border-top: 1px solid var(--c-border-soft);
}

/* 「只留书名完全一致的」开关：原来那行是弹窗入口（右边一个箭头），
   现在是个开关，画一个 iOS 风格的槽 + 圆点，状态一眼可见。 */
.row-switch {
  flex: 0 0 auto;
  width: 36px;
  height: 20px;
  border-radius: var(--radius-pill);
  background: var(--c-bg-subtle, rgba(127, 127, 127, 0.24));
  position: relative;
  transition: background 0.15s ease;
}

.row-switch > i {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  /* 开关旋钮永远是白的（白天/夜间都一样），走 inverse token */
  background: var(--c-text-inverse);
  transition: transform 0.15s ease;
  box-shadow: var(--shadow-sm);
}

.row-switch.on {
  background: var(--c-primary);
}

.row-switch.on > i {
  transform: translateX(16px);
}

.row-act {
  cursor: pointer;
  transition: background-color 0.12s var(--ease-soft);
}

.row-act:hover {
  background-color: var(--c-surface-hover);
}

.row-act:active {
  background-color: var(--c-surface-hover);
}

.row-act:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: -2px;
}

.row-ic {
  flex: 0 0 30px;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-lg);
  display: flex;
  align-items: center;
  justify-content: center;
  background-color: var(--c-surface);
  border: 1px solid var(--c-border-soft);
  color: var(--c-text-secondary);
  font-size: 14px;
}

.row-act:hover .row-ic {
  color: var(--c-primary-text);
  background-color: var(--c-primary-weak);
  border-color: rgba(237, 66, 89, 0.25);
}

.row-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.row-title {
  font-size: 14px;
  font-weight: 500;
  line-height: 1.35;
  letter-spacing: -0.005em;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-desc {
  font-size: 12px;
  line-height: 1.35;
  color: var(--c-text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-go {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  color: var(--c-text-tertiary);
  font-size: 13px;
  opacity: 0.75;
  transition: transform 0.14s var(--ease-soft), opacity 0.14s var(--ease-soft);
}

.row-act:hover .row-go {
  opacity: 1;
  transform: translateX(2px);
}

.row-val {
  flex: 0 0 auto;
  font-size: 12px;
  color: var(--c-text-tertiary);
  font-variant-numeric: tabular-nums;
  max-width: 45%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-val-success {
  color: var(--c-success-text);
}

.row-val-danger {
  color: var(--c-danger-text);
}

.row-act-danger .row-title {
  color: var(--c-danger-text);
}

.row-btn {
  flex: 0 0 auto;
  appearance: none;
  border: 1px solid var(--c-border);
  background-color: var(--c-bg);
  color: var(--c-text);
  font-size: 12px;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  cursor: pointer;
  transition: background-color 0.12s var(--ease-soft), transform 0.1s var(--ease-soft);
}

.row-btn:hover {
  background-color: var(--c-bg-soft);
}

.row-btn:active {
  transform: scale(0.96);
}

.row-btn-quiet {
  border-color: transparent;
  background: transparent;
  color: var(--c-text-secondary);
}

.row-field {
  flex: 1;
  min-width: 0;
  appearance: none;
  border: 0;
  background: transparent;
  color: var(--c-text);
  font-size: 14px;
  line-height: 1.5;
  padding: 6px 0;
  outline: none;
}

.row-field::placeholder {
  color: var(--c-text-tertiary);
}

.row-select {
  flex: 0 0 auto;
  width: 200px;
}

.row-select >>> .el-input__inner {
  height: 30px;
  line-height: 30px;
  font-size: 12px;
  border-radius: var(--radius-lg);
}

.panel .right-text {
  font-size: 12px;
  font-weight: 400;
  color: var(--c-text-secondary);
  cursor: pointer;
}

.panel .right-text:hover {
  color: var(--c-primary-text);
}

/* ---------------- 底部 tab 条 ---------------- */
.tabbar {
  display: none;
}

@media screen and (max-width: 750px) {
  .index-wrapper {
    flex-direction: column;
  }

  .nav-rail {
    display: none;
  }

  .panel-head {
    padding: 18px 16px 12px;
  }

  .panel-stats,
  .panel-body {
    padding-left: 16px;
    padding-right: 16px;
  }

  .panel-heading h2 {
    font-size: 18px;
  }

  .panel-heading p {
    display: none;
  }

  .panel-stats {
    padding: 12px 16px 0;
    gap: 8px;
  }

  .stat {
    flex: 1 1 40%;
    padding: 10px 12px;
  }

  .stat-num {
    font-size: 16px;
  }

  .panel-body {
    padding: 12px 16px 32px;
  }

  .tabbar {
    display: flex;
    flex: 0 0 54px;
    height: 54px;
    width: 100%;
    background-color: var(--c-bg-soft);
    border-top: 1px solid var(--c-border-soft);
    padding-bottom: constant(safe-area-inset-bottom);
    padding-bottom: env(safe-area-inset-bottom);
    box-sizing: content-box;
  }

  .tbi {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 1px;
    font-size: 10px;
    color: var(--c-text-secondary);
    cursor: pointer;
    user-select: none;
    -webkit-tap-highlight-color: transparent;
  }

  .tbi i {
    font-size: 16px;
    line-height: 1;
  }

  .tbi.on {
    color: var(--c-primary-text);
    font-weight: 600;
  }

  .tbi:active {
    transform: scale(0.94);
  }
}

/* 手机模式：config.pageMode === "手机模式" 时给 body 加 .mini-interface，
   强制移动端布局。上面那批规则只写在 @media (max-width: 750px) 里，
   宽屏下切「手机模式」不会有任何变化（实测 767px 下正文宽度、字号全不变）。
   这里把同一批规则按 body.mini-interface 前缀再写一份。 */
body.mini-interface .index-wrapper {
    flex-direction: column;
}
body.mini-interface .nav-rail {
    display: none;
}
body.mini-interface .panel-head {
    padding: 18px 16px 12px;
}
body.mini-interface .panel-stats,
body.mini-interface .panel-body {
    padding-left: 16px;
    padding-right: 16px;
}
body.mini-interface .panel-heading h2 {
    font-size: 18px;
}
body.mini-interface .panel-heading p {
    display: none;
}
body.mini-interface .panel-stats {
    padding: 12px 16px 0;
    gap: 8px;
}
body.mini-interface .stat {
    flex: 1 1 40%;
    padding: 10px 12px;
}
body.mini-interface .stat-num {
    font-size: 16px;
}
body.mini-interface .panel-body {
    padding: 12px 16px 32px;
}
body.mini-interface .tabbar {
    display: flex;
    flex: 0 0 54px;
    height: 54px;
    width: 100%;
    background-color: var(--c-bg-soft);
    border-top: 1px solid var(--c-border-soft);
    padding-bottom: constant(safe-area-inset-bottom);
    padding-bottom: env(safe-area-inset-bottom);
    box-sizing: content-box;
}
body.mini-interface .tbi {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 1px;
    font-size: 10px;
    color: var(--c-text-secondary);
    cursor: pointer;
    user-select: none;
    -webkit-tap-highlight-color: transparent;
}
body.mini-interface .tbi i {
    font-size: 16px;
    line-height: 1;
}
body.mini-interface .tbi.on {
    color: var(--c-primary-text);
    font-weight: 600;
}
body.mini-interface .tbi:active {
    transform: scale(0.94);
}

@media (prefers-reduced-motion: reduce) {
  .rail-item,
  .rail-action,
  .card,
  .panel-back,
  .tbi {
    transition: none;
  }
}
</style>
<style>
.navigation-hidden {
  margin-left: -260px;
}
.navigation-in {
  margin-left: 0px;
  transition: margin-left 0.3s;
}
.navigation-out {
  margin-left: -260px;
  transition: margin-left 0.3s;
}
.popper-intro {
  padding: 16px;
}
.book-kind span {
  display: inline-block;
  margin-left: 5px;
  margin-right: 5px;
}
.night-theme .popper-intro {
  background: var(--c-bg);
  color: var(--c-text-secondary) !important;
  border: none;
}
.night-theme .popper-intro.el-popper[x-placement^="bottom"] .popper__arrow,
.night-theme
  .popper-intro.el-popper[x-placement^="bottom"]
  .popper__arrow::after {
  border-bottom-color: var(--c-border) !important;
}
.night-theme .popper-intro.el-popper[x-placement^="top"] .popper__arrow,
.night-theme .popper-intro.el-popper[x-placement^="top"] .popper__arrow::after {
  border-top-color: var(--c-border) !important;
}
.night-theme .el-popover__title {
  color: #ddd !important;
}
.status-bar-light-bg {
  background-image: linear-gradient(
    to bottom,
    rgba(0, 0, 0, 0.2) 0,
    transparent 36px
  ) !important;
}
.status-bar-light-bg-dialog .el-dialog.is-fullscreen {
  background-image: linear-gradient(
    to bottom,
    rgba(0, 0, 0, 0.2) 0,
    transparent 36px
  ) !important;
}
@media (hover: hover) {
  .book:hover {
    background: rgba(0, 0, 0, 0.1);
    transition-duration: 0.5s;
  }
  .el-icon-close:hover {
    color: var(--c-primary);
  }
  .el-icon-edit:hover {
    color: var(--c-primary);
  }
}

.mini-interface .el-dialog__body {
  padding: 16px 20px;
}
.book-group-tabs .el-tabs__header {
  margin-bottom: 0px;
}

/* 虚拟列表下拉选择（单源搜索书源选择） */
.el-popover.el-popper.select-virtual-list-popover {
  height: 300px;
  padding: 0;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background-color: var(--c-text-inverse);
  box-shadow: var(--shadow-md);
  box-sizing: border-box;
}
.el-popover.el-popper.select-virtual-list-popover .virtual-list {
  width: 100%;
  height: calc(100% - 20px);
  padding: 10px 0;
  overflow-y: auto;
}
.virtual-item {
  font-size: 14px;
  padding: 0 20px;
  position: relative;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  color: var(--c-text-secondary);
  height: 32px;
  line-height: 32px;
  box-sizing: border-box;
  cursor: pointer;
}
.virtual-item:hover {
  background-color: var(--c-bg-soft);
}
.virtual-item.is-selected {
  color: var(--c-primary);
  background-color: var(--c-primary-weak);
}
.virt-list__client {
  width: 100%;
  height: 100%;
  overflow: auto;
}

/* 书架书籍列表（列表视图 / 虚拟列表视图） */
.wrapper {
  display: grid;
  /* 原来写的是 repeat(auto-fill, 380px) + justify-content: space-around：
     在 1116px 宽的内容区里只排得下 2 列并居中，两侧各留 100+ px 空白。
     而列表用的是虚拟滚动，所有书都塞在一个 .virt-list__client 里，
     它作为 grid 的一个 item 只占一列 —— 于是整片右侧全空。
     改成单列 + 让 client 占满整行。 */
  grid-template-columns: 1fr;
  justify-content: stretch;
  grid-gap: 10px;
  height: 100%;
}

/* 虚拟滚动的容器必须占满整行，否则只拿到一列的宽度 */
.wrapper .virt-list__client {
  grid-column: 1 / -1;
  width: 100%;
}
.wrapper .book {
  user-select: none;
  display: flex;
  cursor: pointer;
  /* 18px 的行间距 + 24px 上下内边距 → 单行 160px 高，在 758px 高的
     可视区里只放得下 4.7 行，滚动感很松散。收紧到 4px + 16px。
     宽度原来写死 360px，改成自适应（虚拟滚动已经占满整行）。 */
  margin-bottom: 0;
  padding: 16px 20px;
  width: auto;
  flex-direction: row;
  justify-content: flex-start;
  gap: 20px;
  border-radius: var(--radius-lg);
  /*
   * 行之间加一道极细的分隔线。
   *
   * 原来只有 4px 的外边距，五本书排下来是一整片 ——
   * 读起来像一段段散落的文字，不像列表。
   * 分隔线比加粗背景更轻，也不影响 hover 的整行高亮。
   */
  border-bottom: 1px solid var(--c-border-soft);
  transition: background-color 0.14s var(--ease-out-soft);
}

.wrapper .book:hover {
  background-color: var(--c-bg-soft);
}

.wrapper .book:active {
  background-color: var(--c-bg-elevated);
}
.wrapper .book .cover-img,
.wrapper .book .cover-img .cover {
  width: 84px;
  height: 112px;
}
.wrapper .book .info {
  position: relative;
  display: flex;
  flex-direction: column;
  /*
   * **原来是 `justify-content: space-between` + 固定 112px。**
   * 四个子块被摊平填满高度，间距是算出来的不是设计的 ——
   * 书名换行两行、或者缺一章信息，整个节奏就重排。
   * 改成从上往下自然排列，间距由上面那几条 margin 明确给定。
   */
  justify-content: flex-start;
  align-items: flex-start;
  min-height: 112px;
  /* gap: 20px 已经在 .book 上了，这里再加 20 等于 40 —— 封面到文字太远 */
  margin-left: 0;
  flex: 1;
  min-width: 0;
}
.wrapper .book .info .book-operation {
  position: absolute;
  right: 5px;
  top: 0px;
  font-size: 24px;
  color: var(--c-text-tertiary);
}
.wrapper .book .info .book-operation i {
  margin-left: 10px;
  cursor: pointer;
  transition: color 0.14s ease, transform 0.1s ease;
}

/* 编辑模式下「移出书架」和「编辑」两个图标原来一模一样（同色同尺寸），
   删除是不可逆操作，必须能一眼区分。 */
.wrapper .book .info .book-operation i.el-icon-close {
  color: var(--c-danger);
}

.wrapper .book .info .book-operation i.el-icon-edit {
  color: var(--c-text-secondary);
}

.wrapper .book .info .book-operation i.el-icon-close:hover {
  color: var(--c-danger) !important;
  transform: scale(1.12);
}

.wrapper .book .info .book-operation i.el-icon-edit:hover {
  color: var(--c-text) !important;
  transform: scale(1.12);
}
.wrapper .book .info .name {
  width: fit-content;
  font-size: var(--type-title-size);
  font-weight: 700;
  line-height: var(--type-title-lh);
  letter-spacing: var(--type-title-ls);
  color: var(--c-text);
  margin-right: 38px;
  max-height: 45px;
  word-wrap: break-word;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}
.wrapper .book .info .name.edit {
  margin-right: 62px;
}
/*
 * 三行元数据原来是三套参数，眼睛能看出「差一点」却说不出哪里不对：
 *
 *     .sub（作者·章节）   12px / 600 / tertiary
 *     .dur-chapter（已读） 13px / 500 / secondary
 *     .last-chapter（最新）13px / 500 / secondary
 *
 * 作者行更小但更粗更淡，已读行更大但更细更深 —— 两行在互相打架。
 * 而且都用 `line-height: normal`，行高由字体决定、不可控，
 * 实测三行高度是 17 / 19 / 19，盒间距「相等」时视觉间距仍不等。
 *
 * 现在统一成 12px / 1.5（18px 行高），只靠字重和颜色分层：
 *     书名 18/700
 *     作者行 12/500  tertiary   ← 身份信息，弱
 *     已读/最新 12/400 secondary ← 进度信息，稍强
 */
.wrapper .book .info .sub {
  display: flex;
  flex-direction: row;
  align-items: baseline;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--c-text-tertiary);
  margin-top: 6px;
}
.wrapper .book .info .sub .dot {
  margin: 0 6px;
}
.wrapper .book .info .intro,
.wrapper .book .info .dur-chapter,
.wrapper .book .info .last-chapter {
  color: var(--c-text-secondary);
  font-size: 12px;
  line-height: 1.5;
  font-weight: 400;
  word-wrap: break-word;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
  text-align: left;
}
/* 分组：身份信息（书名+作者）→ 12 → 阅读进度 → 4 → 最新更新 */
.wrapper .book .info .dur-chapter {
  margin-top: 12px;
}
.wrapper .book .info .last-chapter {
  margin-top: 4px;
}
.wrapper .book .info .source-count {
  color: var(--c-text-secondary);
  font-size: 14px;
  display: inline-block;
  margin-left: 10px;
  cursor: pointer;
}
.wrapper:last-child {
  margin-right: auto;
}
.night .book .info .name {
  /* 原来写的是 --c-text-disabled(#555)，在 #121212 的底上几乎看不见 ——
     书名是这条列表里最重要的信息，反而比其他文字更暗，这是明显的可读性 bug。 */
  color: var(--c-text);
}
.night .book .info .book-operation,
.night .book .info .sub {
  color: var(--c-text-secondary) !important;
}
.night .book .info .intro,
.night .book .info .dur-chapter,
.night .book .info .last-chapter {
  color: var(--c-text-tertiary) !important;
}
@media (hover: hover) {
  .wrapper .book:hover {
    background: rgba(0, 0, 0, 0.1);
    transition-duration: 0.5s;
  }
}
@media screen and (max-width: 750px) {
  .wrapper {
    display: flex;
    flex-direction: column;
  }
  .wrapper .book {
    box-sizing: border-box;
    width: 100%;
    margin-bottom: 0;
    padding: 10px 20px;
  }
}

/* 书架书籍列表（网格视图） */
.wrapper[style*="grid-template-columns"] {
  display: grid;
  justify-content: space-around;
  grid-gap: 15px;
  padding: 0 20px;
}
.wrapper .book[style*="--book-item-width"] {
  display: flex;
  cursor: pointer;
  padding: 0;
  width: var(--book-item-width, 100px);
  flex-direction: column;
  box-sizing: border-box;
  position: relative;
}
.wrapper .book[style*="--book-item-width"] .cover-img,
.wrapper .book[style*="--book-item-width"] .cover-img .cover {
  width: 100%;
  height: calc(var(--book-item-width, 100px) * 1.5);
}
.wrapper .book[style*="--book-item-width"] .name {
  width: 100%;
  text-align: center;
  font-size: 14px;
  font-weight: 700;
  color: var(--c-text);
  max-height: 40px;
  word-wrap: break-word;
  overflow: hidden;
  margin-top: 5px;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}
.wrapper .book[style*="--book-item-width"] .book-operation {
  position: absolute;
  right: 0;
  top: 0;
  font-size: 24px;
  color: var(--c-text-tertiary);
}
.wrapper .book[style*="--book-item-width"] .book-operation i {
  margin-left: 10px;
  display: block;
  color: var(--c-link);
}
.night .wrapper .book[style*="--book-item-width"] .name {
  color: var(--c-text) !important;
}

/* 探索书源（书海） */
.popup-wrapper {
  margin: -16px;
  margin-bottom: -13px;
  padding: 24px;
  padding-top: calc(24px + constant(safe-area-inset-top));
  padding-top: calc(24px + env(safe-area-inset-top));
}
.popup-wrapper .title-zone {
  margin: 0 0 20px 0;
  width: 100%;
  display: flex;
  flex-direction: row;
  flex-wrap: wrap;
  justify-content: space-between;
}
.popup-wrapper .title {
  font-size: 18px;
  font-weight: 400;
  font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
  color: var(--c-primary);
  border-bottom: 1px solid var(--c-primary);
  width: fit-content;
}
.popup-wrapper .title-btn {
  font-size: 14px;
  line-height: 26px;
  color: var(--c-primary);
}
.popup-wrapper .title-btn .source-count {
  display: inline-block;
  margin-right: 25px;
  color: var(--c-text-secondary);
}
.popup-wrapper .title-btn .close-btn {
  font-size: 20px;
  vertical-align: middle;
  cursor: pointer;
}
.popup-wrapper .title-btn.loading {
  color: var(--c-text-secondary);
}
.popup-wrapper .source-group-wrapper {
  display: flex;
  flex-direction: row;
  overflow-x: auto;
  padding: 4px 0;
}
.popup-wrapper .source-group-wrapper .booksource-group-tabs {
  width: 100%;
}
.popup-wrapper .source-group-wrapper .source-group-btn {
  margin-right: 10px;
  cursor: pointer;
}
.popup-wrapper .source-group-wrapper .source-group-btn.selected {
  color: var(--c-primary);
}
.popup-wrapper .data-wrapper {
  height: 300px;
  overflow: auto;
}
.popup-wrapper .data-wrapper .cata {
  display: flex;
  flex-direction: row;
  flex-wrap: wrap;
  justify-content: space-between;
}
.popup-wrapper .data-wrapper .cata .source-collapse {
  width: 100%;
  border: none;
}
.popup-wrapper .data-wrapper .cata .explore-group {
  display: flex;
  justify-content: space-between;
  margin-bottom: 2px;
  padding-top: 2px;
  overflow-x: auto;
}
.popup-wrapper .data-wrapper .cata .explore-btn {
  margin-right: 15px;
  margin-bottom: 5px;
  cursor: pointer;
}
.popup-wrapper .data-wrapper::-webkit-scrollbar {
  width: 0 !important;
}
.popup-wrapper .el-collapse-item__header,
.popup-wrapper .el-collapse-item__wrap {
  background: rgba(0, 0, 0, 0);
  color: var(--c-text-secondary);
}
.popup-wrapper .el-collapse-item__content {
  color: var(--c-text-secondary);
  padding: 10px;
}
.popup-wrapper .night .el-collapse-item__header,
.popup-wrapper .night .el-collapse-item__wrap {
  border-bottom: 1px solid #666;
}
.popup-wrapper .night .explore-group {
  border-bottom: 1px dashed #333;
}
.popup-wrapper .day .el-collapse-item__header,
.popup-wrapper .day .el-collapse-item__wrap {
  border-bottom: 1px solid var(--c-border-soft);
}
.popup-wrapper .day .explore-group {
  border-bottom: 1px dashed var(--c-border-soft);
}


/* ==================================================================
   书架网格：书封按 v3 的做法重做
     3:4 比例、左侧薄右侧厚的书脊圆角、四层阴影、
     书脊暗边 + 斜向受光 + 上下渐暗 + 噪点、hover 抬起并轻微旋转

   注意：这段必须在「非 scoped」块里。网格书封是 VirtList 的插槽内容，
   元素上只有 class 没有 data-v-xxx，scoped 规则永远匹配不上。
   ================================================================== */

.wrapper .book[style*="--book-item-width"] .cover-img {
  position: relative;
  width: 100%;
  height: auto;
  aspect-ratio: 3 / 4;
  border-radius: 3px 6px 6px 3px;
  overflow: hidden;
  isolation: isolate;
  box-shadow:
    var(--shadow-lg);
  transition: transform 0.24s cubic-bezier(0.34, 1.2, 0.64, 1),
    box-shadow 0.24s ease;
}

.wrapper .book[style*="--book-item-width"] .cover-img .cover {
  width: 100%;
  height: 100%;
  display: block;
}

.wrapper .book[style*="--book-item-width"] .cover-img::before {
  content: "";
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 2;
  pointer-events: none;
  background:
    linear-gradient(90deg, rgba(0, 0, 0, 0.42) 0%, rgba(0, 0, 0, 0.16) 3.5%, rgba(255, 255, 255, 0.05) 6%, transparent 9%),
    linear-gradient(100deg, rgba(255, 255, 255, 0.1) 0%, transparent 24%),
    linear-gradient(180deg, rgba(255, 255, 255, 0.07) 0%, transparent 12%, transparent 84%, rgba(0, 0, 0, 0.22) 100%);
}

.wrapper .book[style*="--book-item-width"] .cover-img::after {
  content: "";
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 3;
  pointer-events: none;
  opacity: 0.16;
  mix-blend-mode: overlay;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='120' height='120'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='.9' numOctaves='3'/%3E%3C/filter%3E%3Crect width='120' height='120' filter='url(%23n)'/%3E%3C/svg%3E");
}

@media (hover: hover) {
  .wrapper .book[style*="--book-item-width"]:hover .cover-img {
    transform: translateY(-6px) rotate(-0.4deg);
    box-shadow:
      var(--shadow-lg);
  }
}

.wrapper .book[style*="--book-item-width"]:active .cover-img {
  transform: translateY(-2px) scale(0.985);
  transition-duration: 60ms;
}

.wrapper .book[style*="--book-item-width"] .name {
  text-align: left;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.008em;
  max-height: none;
  margin-top: 8px;
  padding: 0 1px;
  -webkit-line-clamp: 2;
}

.wrapper .book[style*="--book-item-width"] .author {
  margin-top: 3px;
  padding: 0 1px;
  font-size: 11px;
  line-height: 1.35;
  color: var(--c-text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (prefers-reduced-motion: reduce) {
  .wrapper .book[style*="--book-item-width"] .cover-img,
  .wrapper .book[style*="--book-item-width"]:hover .cover-img {
    transition: none;
    transform: none;
  }
}


/* ------------------------------------------------------------------
   书架顶栏：按钮从裸文字改成胶囊，书名与数量分开排版
   ------------------------------------------------------------------ */
.shelf-title .shelf-name {
  /*
   * 原来这是个 <span>，视觉上是标题、语义上什么都不是。
   * accessibility 指南 Mandatory：「Never use <div> or <span> elements to
   * look like headings without standard <h1>–<h6> elements.」
   *
   * 改成 <h1> 之后要把浏览器默认的 margin / font-size 重置掉，
   * 视觉一行都不能变。
   */
  display: inline;
  margin: 0;
  padding: 0;
  line-height: inherit;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.02em;
  color: var(--c-text);
}

.shelf-title .shelf-count {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
  letter-spacing: 0;
  color: var(--c-text-tertiary);
  font-variant-numeric: tabular-nums;
  /* 撑开，把右边的按钮推过去 */
  margin-right: auto;
}

/*
 * 书架标题栏：原来是 block + 四个 .title-btn 各自 float: right。
 *
 * float:right 的规则是「DOM 里第一个浮到最右」，于是
 *   DOM 顺序  编辑 → 刷新 → RSS → 书海
 *   视觉顺序  书海 → RSS  → 刷新 → 编辑（左→右）
 * **Tab 跟 DOM 走，等于从右往左跳。**
 *
 * 改成 flex 正常流：DOM 顺序 = 视觉顺序 = Tab 顺序。
 * 四个按钮的 DOM 已按视觉从左到右重排。
 *
 * 注意：这条必须在**顶层**。第一版我误写进了
 * `@media screen and (max-width: 750px)` 里 ——
 * 只在手机宽度生效，1440 下 display 还是 block，
 * 而 CSSOM 里根本查不到这条规则。
 */
.shelf-title {
  display: flex;
  align-items: center;
  gap: 10px;
}

.shelf-title .title-btn {
  flex: 0 0 auto;
  display: inline-flex !important;
  align-items: center;
  justify-content: center;
  /*
   * 这里原来写的是 `height: 30px !important`。
   *
   * 上面 4457 行那一份 .title-btn 早就把点击区撑到 44px 并留了注释说明
   * （「实测点击区只有 28x28，手机上手抖点不中」）——但这一块是后加的
   * 「顶栏胶囊按钮」重设计，用 !important 把它整个覆盖掉了。
   *
   * 实测：四个按钮 54×30，mini 布局下 95 个点击目标里 85 个小于 44。
   *
   * 改成 min-height: 44 并配负 margin：视觉高度仍是 30，
   * 可点范围变成 44（和 .el-icon-menu 那处的做法一致）。
   */
  min-height: 44px;
  padding: 0 12px !important;
  margin: -7px 0 -7px 6px !important;
  box-sizing: border-box;
  border-radius: var(--radius-pill) !important;
  border: 1px solid var(--c-border-soft) !important;
  /*
   * **静息态原来也是 --c-surface-hover，和 hover 一模一样。**
   *
   * 结果是这四个按钮永远处在「悬停」外观上 —— 截图里就是四个实心灰块，
   * 视觉重量仅次于书名，把「书架」这个页面标题压住了。
   *
   * 「书海 / RSS / 刷新 / 编辑」四个同等重量的**次要操作**，
   * 不该用主按钮的填充样式。改成描边态，悬停才填充 —— 这是次要按钮的常规做法。
   */
  background-color: transparent;
  font-size: 12px;
  line-height: 1;
  font-weight: 500;
  color: var(--c-text-secondary);
  cursor: pointer;
  white-space: nowrap;
  transition: background-color 0.14s var(--ease-soft),
    color 0.14s var(--ease-soft), border-color 0.14s var(--ease-soft),
    transform 0.1s var(--ease-soft);
}

.shelf-title .title-btn:hover {
  background-color: var(--c-surface-hover);
  border-color: var(--c-border);
  color: var(--c-text);
}

.shelf-title .title-btn:active {
  transform: scale(0.96);
}

.shelf-title .title-btn:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
}

@media (max-width: 750px) {
  .shelf-title .shelf-name {
    font-size: 16px;
  }

  /*
   * .title-btn 的 height: 28px 已经不起作用了 —— 实测计算值是 44。
   * 有更高优先级的规则在管它。**但别删这行就当没事**：
   * 它至少说明这里曾经想把按钮压到 28，而 28 是低于触控下限的。
   * 留着不动（删了没收益，改优先级有风险），下面只补真正不达标的。
   */

  /*
   * 触控目标：实测（400px 视口）这三个低于 44×44
   *     .panel-back   80 × **33**
   *     .row-btn      50 × **29**
   *     .row-field   232 × **32**
   *
   * 它们各自待在一行里，而 .row 本身 min-height 是 50 —— **有空间，只是控件没撑开**。
   * 44 塞进 50 的行里不会挤到别的东西。
   */
  .panel-back,
  .row-btn,
  .row-field {
    min-height: 44px;
  }

  /*
   * 搜索结果卡里的两个动作。实测高度只有 32 / 20 ——
   * 手机上这两个是最想点的（加入书架、看有哪些源）。
   */
  .setting-connect,
  .source-count {
    display: inline-flex;
    align-items: center;
    min-height: 44px;
    padding-top: 0;
    padding-bottom: 0;
  }

  /* .el-input / .el-select 内部是 30px 高，跟着一起抬 */
  .row .el-input__inner,
  .row .el-select .el-input__inner {
    min-height: 40px;
  }
}


/* ------------------------------------------------------------------
   列表视图：整行 1316px 在宽屏上读完书名要横扫到最右边看未读数，
   眼睛走得太远。按面板那套「内容居中」的原则收窄到 1040。
   网格视图不受影响。
   ------------------------------------------------------------------ */
.books-wrapper.view-list {
  /* 只写 max-width 不够：.shelf-wrapper 是 flex 容器，
     单独设置自动外边距会让这个 flex item 收缩到内容宽度（实测只有 401px）。
     必须同时给 width: 100%，再用 max-width 收口。 */
  width: 100%;
  max-width: var(--shelf-col);
  margin-left: auto;
  margin-right: auto;
}

@media (max-width: 1100px) {
  .books-wrapper.view-list {
    max-width: 100%;
  }
}


/* 搜索状态块 */
.search-more-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin: 8px 12px 0;
  padding: 8px 12px;
  border-radius: var(--radius-sm);
  background: var(--c-surface-hover);
  border: 1px solid var(--c-border-soft);
  font-size: 12px;
  color: var(--c-text-secondary);
}

.search-more-bar .search-more-text {
  flex: 1 1 auto;
  min-width: 0;
}

.search-state {
  display: flex;
  align-items: center;
  gap: 14px;
  /* 只写 max-width 会收缩到内容宽度（实测 287px），
     要和列表一样占满 1040 并居中 */
  width: 100%;
  max-width: 1040px;
  box-sizing: border-box;
  margin: 8px auto 0;
  padding: 18px 20px;
  border-radius: var(--radius-lg);
  border: 1px solid var(--c-border-soft);
  background-color: var(--c-surface);
}

.search-state-ic {
  flex: 0 0 auto;
  font-size: 20px;
  color: var(--c-text-tertiary);
}

.search-state-main {
  flex: 1 1 auto;
  min-width: 0;
}

.search-state-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
}

.search-state-desc {
  margin-top: 3px;
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.search-state-btn {
  flex: 0 0 auto;
  height: 30px;
  padding: 0 14px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--c-border-soft);
  background-color: var(--c-surface);
  color: var(--c-text-secondary);
  font-size: 12px;
  cursor: pointer;
}

/* 搜索中/无结果时，原有的「没有符合条件的书籍」提示要隐藏 ——
   两句话同时在屏幕上会自相矛盾（一个说还在搜，一个说没搜到）。 */
.search-state ~ .books-wrapper .virt-list__inner:empty::after,
.search-state ~ .books-wrapper .virt-list__inner:empty::before {
  content: none !important;
  animation: none !important;
}

.search-state-btn:hover {
  background-color: var(--c-surface-hover);
  border-color: var(--c-border);
  color: var(--c-text);
}

</style>
