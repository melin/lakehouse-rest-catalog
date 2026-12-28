<!-- SPDX-License-Identifier: Apache-2.0 -->
<template>
  <div class="pc-callback">
    <div class="pc-callback-card">
      <div class="pc-callback-brand">
        <div class="pc-callback-mark">P</div>
        <div>
          <div class="pc-callback-name">LakeHouse Catalog</div>
          <div class="pc-callback-sub">正在完成登录</div>
        </div>
      </div>

      <template v-if="phase === 'working'">
        <div class="pc-callback-hint">
          <el-icon class="is-loading"><Loading /></el-icon>
          <span>{{ status }}</span>
        </div>
      </template>

      <template v-else-if="phase === 'failed'">
        <!-- 分类结论 + 为什么 + 下一步；原文收在折叠区。
             这里不再用 el-alert：它的正文是「一句说明」，而失败要交代三件事。
             本页的所有失败都发生在一个刚被整页跳转过来的空白页面上，
             没有别的地方能看到这些信息的上下文 -->
        <SsoDiagnosis :diagnosis="diagnosis" />
        <el-button type="primary" class="pc-callback-submit" size="large" @click="backToLogin">
          返回登录页
        </el-button>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { Loading } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'

import SsoDiagnosis from '@/components/SsoDiagnosis.vue'
import { clearPending, completeAuthorization } from '@/api/oidc.js'
import { auth } from '@/store/auth.js'
import { diagnoseSsoError } from '@/utils/ssoDiagnostics.js'

/**
 * OIDC 回调页。
 *
 * <p>它是一次**整页跳转**的终点：IdP 认证完把浏览器送到这里，带着授权码。
 * 这一步必须在浏览器里做，因为 PKCE 的 `code_verifier` 只在本标签页的
 * sessionStorage 里，服务端没有它——这正是把授权码换成令牌的权利绑在
 * 「发起登录的那个浏览器」上的手段。
 *
 * <p>换到令牌之后**不直接放行**，而是交给服务端验一次
 * （{@code auth.adopt} 会去问 {@code /api/console/v1/auth}）。
 * 受众不匹配、签发者不对、主体取不到——这三种失败在浏览器里都看不出来，
 * 只有服务端知道。在这里挡住，比让人带着废令牌进控制台、然后到处 401 要清楚得多。
 */
const route = useRoute()
const router = useRouter()

const phase = ref('working')
const status = ref('正在换取令牌…')
const error = ref('')
/**
 * 已知的分类码。本页**明确知道**原因的几种（拿到了 `error=access_denied`、
 * 查询串里没有 `code`）直接给码；说不清的留给 `ssoDiagnostics` 的规则去匹配原文——
 * 猜错分类比不分类更糟，因为它会把人引向错误的下一步。
 */
const errorCode = ref('')

const diagnosis = computed(() => diagnoseSsoError({ code: errorCode.value, detail: error.value }))

/** 统一的失败出口：三处状态必须一起改，散着写迟早漏一个。 */
function fail(code, message) {
  errorCode.value = code
  error.value = message
  phase.value = 'failed'
}

function backToLogin() {
  router.replace({ name: 'login' })
}

/** 从 URL 查询串里取一个字符串参数。 */
function query(name) {
  const value = route.query[name]
  return typeof value === 'string' ? value : ''
}

async function complete() {
  // IdP 拒绝授权（用户点了取消、scope 未批准等）：错误在查询串里，没有 code 可换
  const idpError = query('error')
  if (idpError) {
    clearPending()
    // 用户主动取消不是故障，措辞上不要说得像出错；分类码两种都给 access_denied
    // （那是这一族唯一的分类），具体区别留在原文里
    const description = query('error_description')
    fail(
      'access_denied',
      idpError === 'access_denied'
        ? '身份提供方拒绝了这次授权（通常是点了取消，或该账号未被允许使用此应用）'
        : `${idpError}${description ? `：${description}` : ''}`,
    )
    return
  }

  const code = query('code')
  if (!code) {
    clearPending()
    fail('callback', '回调地址里没有授权码。直接访问本地址是无效的，请从登录页发起 SSO 登录。')
    return
  }

  // OIDC 的端点由服务端下发，因此先问一次。守卫不拦本页（meta.public），
  // 所以这一步得自己做
  if (!(await auth.ensureChecked(true))) {
    clearPending()
    fail('unreachable', `无法读取服务端的 OIDC 配置：${auth.state.error}`)
    return
  }
  if (!auth.state.oidc) {
    clearPending()
    fail('oidc_disabled', '服务端当前没有启用 OIDC 登录方式，无法完成这次回调。')
    return
  }

  let issued
  try {
    issued = await completeAuthorization(auth.state.oidc, { code, state: query('state') })
  } catch (cause) {
    // 换令牌失败：原文里通常带 IdP 的 error（invalid_grant / invalid_client / …），
    // 交给规则匹配比这里再判一遍准
    fail('', cause?.message || String(cause))
    return
  }

  status.value = '正在让服务端确认这个令牌…'
  const adopted = await auth.adopt(issued.token)
  if (!adopted.ok) {
    fail('', adopted.error)
    return
  }

  // 只接受站内路径：`returnTo` 是发起登录时写进 sessionStorage 的，
  // 但 sessionStorage 属于本页面源，仍然按不可信输入处理
  const returnTo = issued.returnTo
  router.replace(
    returnTo && returnTo.startsWith('/') && !returnTo.startsWith('//')
      ? returnTo
      : { name: 'dashboard' },
  )
}

onMounted(complete)
</script>

<style scoped>
.pc-callback {
  min-height: 100%;
  display: grid;
  place-items: center;
  padding: 32px 20px;
  background:
    radial-gradient(1100px 460px at 12% -12%, rgba(29, 78, 216, 0.14), transparent 62%),
    var(--pc-page-bg);
}

.pc-callback-card {
  width: 100%;
  max-width: 460px;
  padding: 32px;
  background: var(--pc-surface);
  border: 1px solid var(--pc-border);
  border-radius: var(--pc-radius);
  box-shadow: 0 10px 30px rgba(16, 24, 40, 0.09), 0 2px 6px rgba(16, 24, 40, 0.05);
}

.pc-callback-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 22px;
}

.pc-callback-mark {
  width: 44px;
  height: 44px;
  border-radius: var(--pc-radius);
  display: grid;
  place-items: center;
  background: linear-gradient(140deg, #3b82f6, #1d4ed8);
  color: #fff;
  font-weight: 700;
  font-size: 20px;
  flex-shrink: 0;
}

.pc-callback-name {
  font-size: 19px;
  font-weight: 600;
}

.pc-callback-sub {
  margin-top: 2px;
  color: var(--pc-text-dim);
  font-size: 13px;
}

.pc-callback-hint {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--pc-text-dim);
  font-size: 14px;
}

.pc-callback-submit {
  width: 100%;
}
</style>
