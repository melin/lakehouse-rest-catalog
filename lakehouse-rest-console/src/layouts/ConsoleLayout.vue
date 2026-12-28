<!-- SPDX-License-Identifier: Apache-2.0 -->
<template>
  <div class="pc-shell">
    <aside class="pc-sidebar pc-scroll" :class="{ 'pc-sidebar--collapsed': collapsed }">
      <div class="pc-brand">
        <div class="pc-brand-mark">P</div>
        <div class="pc-brand-text">
          <div class="pc-brand-name">LakeHouse Catalog</div>
          <div class="pc-brand-sub">管理控制台</div>
        </div>
        <!-- 收缩入口：Logo 旁的汉堡切换，默认展开、不持久化（每次都展开） -->
        <el-button
          class="pc-brand-toggle"
          size="small"
          text
          circle
          :aria-label="collapsed ? '展开侧边栏' : '收起侧边栏'"
          @click="toggleSidebar"
        >
          <el-icon><component :is="collapsed ? 'Expand' : 'Fold'" /></el-icon>
        </el-button>
      </div>

      <nav class="pc-nav">
        <div v-for="group in groups" :key="group.group" class="pc-nav-group">
          <div class="pc-nav-label">{{ group.group }}</div>
          <RouterLink
            v-for="item in group.items"
            :key="item.name"
            :to="item.path"
            class="pc-nav-item"
            :class="{ 'is-active': isActive(item) }"
          >
            <!-- 收缩态下只剩图标，hover 时给出文字提示；展开态关掉提示 -->
            <el-tooltip :content="item.title" placement="right" :disabled="!collapsed">
              <el-icon class="pc-nav-icon"><component :is="item.icon" /></el-icon>
            </el-tooltip>
            <span>{{ item.title }}</span>
          </RouterLink>
        </div>
      </nav>

      <div class="pc-sidebar-foot">
        <div class="pc-foot-line">
          <span class="pc-foot-key">服务端</span>
          <span class="pc-foot-val pc-mono">{{ credentials.baseUrl || '同源' }}</span>
        </div>
        <div class="pc-foot-line">
          <span class="pc-foot-key">令牌</span>
          <span class="pc-foot-val">
            <el-tag v-if="credentials.configured" size="small" type="success" effect="dark">已配置</el-tag>
            <el-tag v-else size="small" type="info" effect="plain">未配置</el-tag>
          </span>
        </div>
      </div>
    </aside>

    <div class="pc-main">
      <header class="pc-header">
        <el-breadcrumb separator="/" class="pc-crumbs">
          <el-breadcrumb-item v-for="(item, index) in trail" :key="index" :to="item.to">
            {{ item.text }}
          </el-breadcrumb-item>
        </el-breadcrumb>

        <div class="pc-spacer" />

        <div class="pc-header-ctl">
          <span class="pc-header-label">当前 Catalog</span>
          <el-select
            :model-value="session.state.selectedCatalog"
            class="pc-catalog-select"
            size="small"
            placeholder="未选择"
            :loading="session.state.loadingCatalogs"
            @update:model-value="onSelectCatalog"
          >
            <el-option v-for="catalog in session.state.catalogs" :key="catalog.name" :label="catalog.name" :value="catalog.name" />
          </el-select>
        </div>

        <el-tooltip :content="theme.state.mode === 'dark' ? '切换到浅色' : '切换到深色'" placement="bottom">
          <el-button size="small" text circle @click="theme.toggle()">
            <el-icon><component :is="theme.state.mode === 'dark' ? 'Sunny' : 'Moon'" /></el-icon>
          </el-button>
        </el-tooltip>

        <el-tooltip content="重新加载当前页面数据" placement="bottom">
          <el-button size="small" text circle @click="refresh">
            <el-icon><Refresh /></el-icon>
          </el-button>
        </el-tooltip>

        <!-- 服务端认可手上的令牌时才显示「你是谁」。
             令牌来自哪条路径（客户端凭据 / SSO / 手填的静态令牌）放在提示里：
             服务端不保存会话，说清楚来源才不至于让人以为注销了某个服务端会话 -->
        <div v-if="auth.state.authenticated" class="pc-header-user">
          <span class="pc-header-divider" />
          <el-tooltip :content="`令牌来源：${auth.state.sourceLabel}`" placement="bottom">
            <el-icon class="pc-header-user-icon"><UserFilled /></el-icon>
          </el-tooltip>
          <span class="pc-header-user-name">{{ auth.state.displayName || auth.state.principal }}</span>
          <el-tooltip :content="logoutHint" placement="bottom">
            <el-button size="small" text circle @click="logout">
              <el-icon><SwitchButton /></el-icon>
            </el-button>
          </el-tooltip>
        </div>
      </header>

      <main class="pc-content pc-scroll">
        <slot />
      </main>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'

import { navGroups } from '@/router/index.js'
import { REFRESH_EVENT } from '@/composables/index.js'
import { auth } from '@/store/auth.js'
import { credentials } from '@/store/credentials.js'
import { session } from '@/store/session.js'
import { theme } from '@/store/theme.js'

const route = useRoute()
const router = useRouter()

/**
 * 侧边栏收缩状态。
 *
 * <p>默认展开（每刷新一次都回到展开）：收缩只影响当前会话的视觉，不值得持久化到
 * localStorage——那样会有人「上次收起了，这次也收起」，与「每次都默认展开」的诉求相悖。
 */
const collapsed = ref(false)

function toggleSidebar() {
  collapsed.value = !collapsed.value
}

const groups = navGroups()

/** 当前菜单高亮：自身命中，或本页声明了 `meta.parent` 指向它。 */
function isActive(item) {
  return route.name === item.name || route.meta?.parent === item.name
}

/**
 * 退出按钮的提示语。
 *
 * <p>两种情况要做的事不同，提示也不能一样：SSO 登录时会连 IdP 的会话一起结束
 * （浏览器会离开本应用），其余情况只是忘掉本机令牌。写成一句「忘掉本机保存的令牌」
 * 会让 SSO 用户以为点完还留在原地，而实际浏览器已经跳走了；反过来写「已退出登录」
 * 则是句假话——令牌在有效期内仍然有效。
 */
const logoutHint = computed(() => {
  const endsSsoSession = Boolean(auth.state.oidc?.endSessionEndpoint) && auth.state.source === 'oidc'
  return endsSsoSession
    ? '退出登录（同时结束身份提供方的会话）'
    : '退出登录（忘掉本机保存的令牌）'
})

/**
 * 面包屑。分组名不进链接——分组本身不是页面，写成链接会指向 404。
 * 表详情页把「目录浏览」作为上一级，带上当前的查询串以免回去时丢了选中的目录。
 */
const trail = computed(() => {
  const meta = route.meta || {}
  const items = [{ text: '控制台', to: { name: 'dashboard' } }]
  if (meta.group && meta.group !== '概览') {
    items.push({ text: meta.group })
  }
  if (meta.parent) {
    const parent = router.getRoutes().find((candidate) => candidate.name === meta.parent)
    if (parent) {
      items.push({ text: parent.meta?.title || meta.parent, to: { name: meta.parent, query: route.query } })
    }
  }
  items.push({ text: meta.title || '未找到' })
  return items
})

/**
 * 切换当前 catalog，并把页面带到新目录下。
 *
 * <p>三类页面的「当前目录」来源不同，跟着过去的方式也就不同：目录浏览把它放在
 * **URL query**（`?catalog=`，页面以 query 为准，见 `BrowseView` 的 `prefix`）；
 * 表详情放在**路由参数** `:prefix`；目录详情（管理 API）带的本来就是目录名本身。
 * 这三处的 URL 都写着旧目录，原地刷新改不动它——刷新出来还是旧目录的数据，
 * 看起来像没生效，而顶栏选择器已经跳到了新值，两边对不上。
 *
 * <p>目录浏览这一条最容易漏：它自己的路由没有 `meta.parent`（它是别人的父级），
 * 只判 `meta.parent === 'browse'` 会把它漏到 `refresh()` 分支里，于是出现
 * 「选了另一个 catalog，页面纹丝不动」。所以这里把 `route.name === 'browse'`
 * 与 `meta.parent === 'browse'` 并到一起判。
 *
 * <p>其余页面读的是 `session.selectedCatalog`，切完广播一次刷新即可。
 */
function onSelectCatalog(name) {
  session.selectCatalog(name)
  if (route.name === 'browse' || route.meta?.parent === 'browse') {
    // 同目录重选不跳：vue-router 会警告重复导航，且会把已选中的库冲掉
    if (route.query.catalog === name) return
    // 不带 database：新目录下多半没有同名的库，交给浏览页落到第一个
    router.push({ name: 'browse', query: { catalog: name } })
    return
  }
  if (route.meta?.parent === 'catalogs') {
    router.push({ name: 'catalogDetail', params: { catalogName: name } })
    return
  }
  refresh()
}

function refresh() {
  session.loadCatalogs().catch(() => {})
  window.dispatchEvent(new Event(REFRESH_EVENT))
}

/**
 * 退出登录。
 *
 * <p>会话与「当前目录、服务端元数据」这些缓存一起清掉：它们是在上一个身份的
 * 权限下取回来的，留着会让下一个登录者看到不属于自己的列表。
 *
 * <p><b>本机这一侧只是忘掉令牌</b>——服务端不保存登录状态（令牌是自包含的 JWT），
 * 没有可以作废的东西。令牌在自身的有效期内仍然有效。
 *
 * <p><b>SSO 登录时会先离开本应用。</b>IdP 那边的会话不归本机管：清掉令牌之后
 * 那个人在浏览器里仍是登录状态，下一个人点「登录」会直接进来。所以登出要把
 * 浏览器送到 IdP 的登出端点（地址由 {@link auth.logout} 算出来）。这一步是整页跳转
 * 而不是路由跳转——目标是另一个域。
 *
 * <p>登出后是否跳登录页取决于服务端：不需要令牌的部署里，登出只是清掉本机令牌，
 * 把人赶到登录页反而奇怪（那里会告诉他「服务端未要求登录」）。
 */
async function logout() {
  const redirectUrl = await auth.logout()
  session.reset()
  if (redirectUrl) {
    window.location.assign(redirectUrl)
    return
  }
  if (auth.loginRequired()) {
    router.replace({ name: 'login' })
    return
  }
  refresh()
}

onMounted(() => {
  // 数据加载放在这里而不是 main.js：需要登录的服务端上，登录页不该发这些请求
  // （只会拿到两个 401，还会在概览页留下两条并不成立的错误提示）。
  // 本布局只在非 public 路由下渲染，所以到达这里就意味着已经过了登录守卫。
  session.bootstrap()
})
</script>

<style scoped>
.pc-shell {
  display: flex;
  height: 100%;
}

/* --- 侧边栏 ----------------------------------------------------------- */

.pc-sidebar {
  width: var(--pc-sidebar-w);
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background: var(--pc-sidebar-bg);
  color: var(--pc-sidebar-fg);
  overflow-y: auto;
  transition: width 0.18s ease;
}

/* --- 收缩态：只剩图标，整列居中 ------------------------------------ */

.pc-sidebar--collapsed {
  width: var(--pc-sidebar-w-collapsed);
}

.pc-sidebar--collapsed .pc-brand-text,
.pc-sidebar--collapsed .pc-nav-label,
.pc-sidebar--collapsed .pc-sidebar-foot,
.pc-sidebar--collapsed .pc-nav-item span {
  display: none;
}

/* 品牌区在收缩态改为纵向居中：Logo 在上、切换按钮在下 */
.pc-sidebar--collapsed .pc-brand {
  flex-direction: column;
  gap: 12px;
  padding: 18px 0 14px;
}

.pc-sidebar--collapsed .pc-brand-toggle {
  margin: 0;
}

/* 导航项只留图标并居中（图标本身已是 16px，整列靠 width 收成 64px） */
.pc-sidebar--collapsed .pc-nav {
  padding: 8px 0 18px;
}

.pc-sidebar--collapsed .pc-nav-item {
  justify-content: center;
  padding: 10px 0;
}

.pc-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 18px 16px;
}

.pc-brand-mark {
  width: 34px;
  height: 34px;
  border-radius: var(--pc-radius);
  display: grid;
  place-items: center;
  background: linear-gradient(140deg, #3b82f6, #1d4ed8);
  color: #fff;
  font-weight: 700;
  font-size: 17px;
}

.pc-brand-name {
  font-size: 15px;
  font-weight: 600;
  color: #eaf0fa;
  letter-spacing: 0.3px;
}

.pc-brand-sub {
  font-size: 13px;
  color: var(--pc-sidebar-dim);
  margin-top: 1px;
}

/* 切换按钮推到品牌行最右；收缩态下改纵向居中（见上面的 --collapsed 规则） */
.pc-brand-toggle {
  margin-left: auto;
  color: var(--pc-sidebar-dim);
}

.pc-brand-toggle:hover {
  color: var(--pc-sidebar-fg);
}

.pc-nav {
  flex: 1;
  padding: 8px 12px 18px;
}

.pc-nav-group + .pc-nav-group {
  margin-top: 18px;
}

.pc-nav-label {
  padding: 0 10px 8px;
  font-size: 12.5px;
  letter-spacing: 0.8px;
  text-transform: uppercase;
  color: var(--pc-sidebar-dim);
}

.pc-nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  margin-bottom: 2px;
  border-radius: var(--pc-radius);
  color: var(--pc-sidebar-fg);
  text-decoration: none;
  font-size: 14px;
  transition: background 0.15s ease, color 0.15s ease;
}

.pc-nav-item:hover {
  background: var(--pc-sidebar-hover);
}

.pc-nav-item.is-active {
  background: var(--pc-sidebar-active);
  color: var(--pc-sidebar-active-fg);
  font-weight: 600;
}

.pc-nav-icon {
  font-size: 16px;
  opacity: 0.9;
}

.pc-sidebar-foot {
  padding: 14px 18px 18px;
  border-top: 1px solid rgba(255, 255, 255, 0.07);
  font-size: 12.5px;
  color: var(--pc-sidebar-dim);
}

.pc-foot-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 26px;
}

.pc-foot-val {
  color: var(--pc-sidebar-fg);
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* --- 主区 ------------------------------------------------------------- */

.pc-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.pc-header {
  height: 58px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 24px;
  background: var(--pc-surface);
  border-bottom: 1px solid var(--pc-border);
}

.pc-crumbs {
  font-size: 13.5px;
}

.pc-header-ctl {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pc-header-label {
  font-size: 13px;
  color: var(--pc-text-dim);
}

.pc-catalog-select {
  width: 176px;
}

/* 登录用户。只在服务端认可一个会话时出现（见模板里的说明） */
.pc-header-user {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pc-header-divider {
  width: 1px;
  height: 20px;
  margin: 0 6px;
  background: var(--pc-border);
}

.pc-header-user-icon {
  font-size: 17px;
  color: var(--pc-text-dim);
}

.pc-header-user-name {
  font-size: 13.5px;
  font-weight: 600;
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pc-content {
  flex: 1;
  overflow-y: auto;
}
</style>
