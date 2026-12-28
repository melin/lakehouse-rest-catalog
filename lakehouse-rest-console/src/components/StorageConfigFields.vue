<template>
  <div class="pc-storage">
    <!--
      标签在左、控件在右（`.pc-form-label-left`，全局样式）：这一节的字段名都短
      （region / endpoint / roleArn / accessKeyId），而这一份配置要跟第 3 节的
      「凭据来源」判定对照着读——标签在上时每个字段两行，一屏只放得下五六个。
      列宽由全局变量 `--pc-form-label-w` 给，不在这里另写一个数值。
    -->
    <el-form
      label-position="right"
      label-width="var(--pc-form-label-w)"
      size="small"
      class="pc-form pc-form-label-left"
    >
      <el-form-item required>
        <template #label>
          <FieldLabel label="存储类型">
            仅可选择本部署已接入的存储实现（{{ supportedTypes.join(' / ') || '未知' }}），
            由服务端 <code>lakehouse.rest.file-io.type</code> 决定。
            <template v-if="unknownType">
              当前值 <code>{{ unknownType }}</code> 不在本控制台的类型表里，
              保存时会原样带回，不会被改写。
            </template>
          </FieldLabel>
        </template>
        <!--
          按钮组而不是下拉：七种存储之间的差别只在上方那句说明里，下拉把它们藏进
          一个需要点开的浮层，选完就再也看不到「另外六种是什么」。
          未接入的类型**仍然列出来**（灰掉），因为「这里能选 S3、不能选 OSS」
          会让人去查 lakehouse.rest.file-io.type；直接不显示只会像界面漏了一项。
        -->
        <div class="pc-seg">
          <span
            v-if="unknownType"
            class="pc-seg-item"
            :class="{ 'is-on': form.storageType === unknownType }"
          >{{ unknownType }}（未识别）</span>
          <span
            v-for="type in orderedTypes"
            :key="type"
            class="pc-seg-item"
            :class="{ 'is-on': selectedType === type, 'is-disabled': isUnsupported(type) }"
            @click="selectType(type)"
          >{{ type === 'COMPAT' ? 'S3 兼容存储' : storageTypeLabel(type) }}</span>
        </div>
      </el-form-item>


      <el-form-item v-if="compatible" label="存储厂商" required>
        <el-select :model-value="vendor" @change="changeVendor">
          <el-option v-for="(name,id) in vendors" :key="id" :label="name" :value="id" />
        </el-select>
      </el-form-item>
      <template v-if="regions[form.storageType]">
        <el-form-item label="区域" required>
          <el-select v-model="region" filterable allow-create default-first-option placeholder="搜索或输入区域" @change="updateEndpoint">
            <el-option v-for="id in regions[form.storageType]" :key="id" :value="id" :label="id" />
          </el-select>
        </el-form-item>
        <el-form-item label="服务端点" required>
          <el-input v-model="form.extras.endpoint" :readonly="!custom" placeholder="https://storage.example.com" />
          <span v-if="compatible && capabilities && !capabilities.customEndpoints" class="pc-field-note pc-field-note-warn">当前部署未开放自定义端点，请联系管理员授权后使用。</span>
          <el-checkbox v-if="!compatible && !platformIdentity" v-model="custom" :disabled="!custom && !capabilities?.customEndpoints" @change="updateEndpoint">自定义端点</el-checkbox>
          <el-checkbox v-if="form.storageType === 'OSS' && !custom" v-model="internal" @change="updateEndpoint">使用内网</el-checkbox>
        </el-form-item>
      </template>
      <el-form-item label="允许访问位置" required>
        <div class="pc-repeat">
          <div v-for="(uri, index) in form.allowedLocations" :key="index" class="pc-repeat-row">
            <el-input v-if="form.storageType === 'FILE' || !scheme" v-model="form.allowedLocations[index]" :placeholder="locationPlaceholder" />
            <template v-else>
              <el-input :model-value="parts(uri).bucket" :placeholder="form.storageType === 'AZURE' ? '容器@账户.dfs.core.windows.net 或完整 URI' : '桶名或完整 URI'" @input="locationInput(index, $event, false)">
                <template #prepend>{{ parts(uri).prefix }}</template>
              </el-input>
              <el-input :model-value="parts(uri).path" :placeholder="platformIdentity ? '已授权的目录前缀' : '目录前缀（可选）'" @input="locationInput(index, $event, true)" />
            </template>
            <el-button size="small" text type="danger" aria-label="删除位置" @click="removeLocation(index)"><el-icon><Delete /></el-icon></el-button>
          </div>
          <el-button v-if="!['CAM_ROLE', 'OBS_AGENCY', 'MANAGED_IDENTITY'].includes(method) || !form.allowedLocations.length" size="small" text type="primary" @click="form.allowedLocations.push('')"><el-icon><Plus /></el-icon>添加位置</el-button>
          <span class="pc-field-note">首项用作仓库根目录</span>
        </div>
      </el-form-item>

      <!--
        「保存后凭据从哪来」的预览。位置刻意在「允许位置」之后：它要等填了位置才出现，
        放在上面就会在用户正在输入时把输入框顶下去。而它又必须靠前——
        它描述的是**整份配置**的后果，roleArn 藏在下面的折叠区里，改完那一项
        要立刻看见结论，不该再往下翻。

        三档里后两档（转发长期密钥 / 不下发）在客户端配置上完全一样，差别只在服务端发哪把
        钥匙；而「填了 roleArn 但没部署签发」这一种，结果与「什么都没填」也一样。
        这句话只有服务端算得准，因此这里显示的是它的判定原文，前端只负责配色与措辞。
      -->
      <div
        v-if="credentialPreview"
        class="pc-cred-preview"
        :class="`is-${credentialPreview.mode.toLowerCase()}`"
      >
        <span class="pc-cred-label">保存后凭据来源：{{ credentialPreview.label }}</span>
        <span class="pc-cred-detail">{{ credentialPreview.detail }}</span>
      </div>

      <!-- COS 的三面差异必须在这里说清楚：把三个面当成一样，等于让两个面静默失败。
           Paimon 用 COSN 原生（凭据能下发、长作业能续）；
           Iceberg 的 HadoopFileIO 不消费 storage-credentials 里的 config，收不到下发凭据；
           Lance 是 Rust connector，根本没有 COSN 实现，只能另建 S3 类型 catalog。 -->
      <TipAlert v-if="form.storageType === 'COS' && method === 'ACCESS_KEY'" type="info" class="pc-storage-carry">
        <template #title>COS 走 COSN 原生，但只有 Paimon 面能收到下发的凭据</template>
        <div class="pc-field-note">
          <b>Paimon</b>：<code>cosn://</code> + <code>fs.cosn.*</code>，服务端下发的密钥生效，
          长作业按 <code>data-token.enabled=true</code> 自行续期。<br />
          <b>Iceberg</b>：没有 COS FileIO，只能 <code>io-impl=HadoopFileIO</code> 并自行配
          <code>spark.hadoop.fs.cosn.*</code>——它不读服务端下发的
          <code>storage-credentials</code>。<br />
          <b>Lance</b>：connector 是 Rust，没有 COSN 实现，请另建一个 S3 类型的 catalog
          走 <code>s3://</code> + COS 的 S3 兼容端点。
        </div>
      </TipAlert>

      <template v-if="form.storageType !== 'FILE'">
        <SectionTitle title="认证配置" />
        <p v-if="legacy" class="pc-field-note pc-field-note-warn">历史配置保持原样。更新存储配置需重新确认身份和凭据。
          <el-button v-if="method" text type="primary" @click="changeMethod(method)">重新配置</el-button></p>
        <el-form-item label="认证方式" required>
          <el-select :model-value="method" placeholder="请选择认证方式" @change="changeMethod">
            <el-option v-for="m in methods" :key="m.authMethod" :value="m.authMethod" :disabled="!m.enabled"
              :label="methodNames[m.authMethod] + (m.enabled ? '' : ' · ' + m.reason)" />
          </el-select>
          <span v-if="!capabilities" class="pc-field-note">尚未获取服务端认证能力，请检查连接。</span>
          <span v-if="!staticCredentialsEnabled && !platformIdentity" class="pc-field-note">密钥保存未启用。管理员可用 openssl rand -base64 32 生成主密钥，配置 lakehouse.rest.storage.credential-secret-key。</span>
        </el-form-item>
        <el-form-item v-if="isRole" label="签名身份来源" required>
          <el-select :model-value="source" placeholder="请选择签名身份" @change="changeSource">
            <el-option v-for="id in selected?.credentialSources || []" :key="id" :value="id"
              :label="id === 'ACCESS_KEY' ? '访问密钥（AK/SK）' : '平台工作负载身份 · ' + (form.storageType === 'OSS' ? capabilities.ossWorkloadProvider : capabilities.workloadProvider)" />
          </el-select>
        </el-form-item>
        <p v-if="isRole" class="pc-field-note">签名身份仅用于扮演目标角色。引擎获得临时凭据。</p>
        <p v-else-if="method === 'CAM_ROLE'" class="pc-field-note">填写已授权的 CAM 角色 ARN。桶名需带 APPID，目录不能为空。平台负责换票。Spark、Flink 长作业需安装腾讯云 COSN 连接器和平台续期插件。</p>
        <p v-else-if="method === 'OBS_AGENCY'" class="pc-field-note">填写创建委托的华为云账号 ID 和委托名称。平台仅签发指定目录的临时凭据。Spark、Flink 长作业需安装 OBS 连接器和平台续期插件。</p>
        <p v-else-if="method === 'MANAGED_IDENTITY'" class="pc-field-note">使用服务端所在虚拟机的系统分配托管身份。填写一个已授权的 abfss:// 目录，引擎只获得目录 SAS。</p>
        <p v-else-if="method === 'WORKLOAD_IDENTITY'" class="pc-field-note">通过 GKE 元数据服务获取身份。填写已授权的 gs:// 桶和目录，引擎只获得限权令牌。</p>
        <p v-else-if="method === 'ACCESS_KEY'" class="pc-field-note">引擎将使用保存在 Catalog 中的长期访问密钥。</p>
        <p v-else-if="method === 'SERVICE_PRINCIPAL'" class="pc-field-note">服务主体用于申请目录级 SAS，客户端密钥不会发给引擎。</p>
        <p v-else-if="method === 'SERVICE_ACCOUNT'" class="pc-field-note">粘贴服务账号密钥 JSON。引擎获得限定访问范围的短期令牌。</p>
        <el-form-item v-if="saved && !rotating" label="凭据">
          已配置（******）<el-button text type="primary" @click="rotating = true">更换密钥</el-button>
        </el-form-item>
        <template v-for="field in authFields" :key="field.key">
          <el-form-item v-if="!saved || rotating || !['clientId','clientSecret','serviceAccountJson'].includes(field.key)"
            :label="labels[field.key]" :required="field.key !== 'externalId' && !(saved && field.key === 'clientId')">
            <el-input v-model="form.extras[field.key]" :type="field.secret ? 'password' : 'text'" autocomplete="off"
              :placeholder="saved && field.key === 'clientId' ? '留空沿用原 ID' : field.placeholder || labels[field.key]" />
          </el-form-item>
        </template>
        <template v-if="supportsStaticCredentials && (!saved || rotating)">
          <el-form-item :label="keyLabels[0]" :required="!saved">
            <el-input v-model="form.accessKeyId" :placeholder="saved ? '留空沿用原 ID' : keyLabels[0]" autocomplete="off" />
          </el-form-item>
          <el-form-item :label="keyLabels[1]" required>
            <el-input v-model="form.secretAccessKey" type="password" autocomplete="new-password" placeholder="密钥仅写入，不回显" />
          </el-form-item>
        </template>
      </template>

      <!-- 存储高级参数：默认收起。
           收起态必须同时给出三件事，否则折叠就退化成「把字段藏起来」：
           ① 归属（标题）；② 计数（徽标）；③ 为什么可以不管它（右侧一行说明）。
           缺 ③，用户会以为这里有必填项而被迫展开——那才是折叠真正的成本。

           为什么自绘而不用 el-collapse：它的类名不是稳定的公开契约（见
           `styles/index.css` 开头），为了 2px 圆角与这套字号去覆盖内部结构，
           比这十几行更脆。键盘可达与语义由 button + aria-* 自己保证。

           为什么用 v-show 而不是 v-if：收起时保留 DOM，展开/收起不重建子控件，
           也就不会打断正在输入的焦点。 -->
      <div v-if="advancedFields.length" class="pc-collapse" :class="{ 'is-open': advancedOpen }">
        <button
          type="button"
          class="pc-collapse-head"
          :aria-expanded="advancedOpen ? 'true' : 'false'"
          @click="advancedOpen = !advancedOpen"
        >
          <span class="pc-caret" aria-hidden="true"></span>
          <span class="pc-collapse-title">存储高级参数</span>
          <span class="pc-collapse-badge" :class="{ 'is-filled': filledAdvancedKeys.length }">
            {{ advancedBadge }}
          </span>
          <span class="pc-collapse-hint">全部留空即用服务端默认值</span>
        </button>

        <div v-show="advancedOpen" class="pc-collapse-body">
          <template v-for="(group, index) in advancedGroups" :key="group.name || index">
            <div v-if="group.name" class="pc-grp">
              <span class="pc-grp-title">{{ group.name }}</span>
              <span class="pc-grp-line"></span>
            </div>
            <el-form-item v-for="field in group.fields" :key="field.key">
              <template #label>
                <FieldLabel :label="labels[field.key] || field.label" :tip="field.hint" />
              </template>
              <el-radio-group v-if="field.key === 'pathStyleAccess'" v-model="form.extras.pathStyleAccess">
                <el-radio :value="true">路径式访问</el-radio><el-radio :value="false">虚拟主机式访问</el-radio>
              </el-radio-group>
              <el-switch v-else-if="field.type === 'bool'" v-model="form.extras[field.key]" :disabled="field.key === 'noInlinePolicy' && (capabilities?.requireSessionPolicy || source === 'WORKLOAD_IDENTITY')" />
              <div v-else-if="field.type === 'list'" class="pc-repeat">
                <div v-for="(_, itemIndex) in form.extras[field.key]" :key="itemIndex" class="pc-repeat-row">
                  <el-input v-model="form.extras[field.key][itemIndex]" size="small" :placeholder="field.placeholder || ''" />
                  <el-button size="small" text type="danger" @click="form.extras[field.key].splice(itemIndex, 1)">
                    <el-icon><Delete /></el-icon>
                  </el-button>
                </div>
                <el-button size="small" text type="primary" @click="form.extras[field.key].push('')">
                  <el-icon><Plus /></el-icon>
                  <span class="pc-repeat-add">添加一项</span>
                </el-button>
              </div>
              <el-input v-else v-model="form.extras[field.key]" :placeholder="field.placeholder || ''" />
            </el-form-item>
          </template>
        </div>
      </div>

      <!-- 收起时把「已填了什么」露出来。编辑一个别人建的 catalog 时，
           没有这一行就会以为这些配置不存在，而它们会被原样提交回服务端。 -->
      <p
        v-if="advancedFields.length && !advancedOpen && filledAdvancedKeys.length"
        class="pc-collapse-summary"
      >
        已填：<code>{{ filledAdvancedKeys.join('、') }}</code>
        （展开可查看；留空的项不会出现在提交体里）
      </p>

      <!-- noInlinePolicy 打开的后果必须留在**折叠区之外**：它是整份配置里唯一一条
           「安全属性被主动降级」的声明，收进折叠区就等于只有点开的人知道。
           那句话本身在前面的「凭据来源」里也有一份（服务端判定），两处都留是因为
           它们回答的问题不同：这里答「我打开了什么」，那里答「这张票长什么样」。 -->
      <p
        v-if="form.storageType === 'S3' && isRole && form.extras.noInlinePolicy"
        class="pc-field-note pc-field-note-warn"
      >
        <code>noInlinePolicy</code> 已打开：服务端 AssumeRole 时不带 inline policy，
        这张票的作用域是<b>角色自身权限</b>，<b>无法按表收窄</b>。
        只有 VAST 这类「收到 <code>Policy</code> 就回 501」的存储才需要它。
      </p>

      <TipAlert
        v-if="carriedKeys.length"
        type="info"
        class="pc-storage-carry"
      >
        <template #title>以下字段没有对应控件，保存时原样带回服务端</template>
        <div class="pc-mono pc-break">{{ carriedKeys.join('、') }}</div>
      </TipAlert>
    </el-form>
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'

import TipAlert from '@/components/TipAlert.vue'
import FieldLabel from '@/components/FieldLabel.vue'
import SectionTitle from '@/components/SectionTitle.vue'
import { useCredentialPreview } from '@/composables/credentialPreview.js'
import { credentialSourceInfo } from '@/utils/credentialSource.js'
import { ElMessageBox } from 'element-plus'
import { camRoleIssue } from '@/utils/storageAuthValidation.js'
import { obsAgencyIssue, inferMethod, methodNames, vendors, regions, endpointFor, availableMethods, soleMethod, locationParts } from '@/utils/storageAuthMethods.js'
import { isUnsupportedStorageType, storageTypeLabel, sortStorageTypes } from '@/utils/storageType.js'

/**
 * `StorageConfigInfo` 的表单。
 *
 * <p>按 `storageType` 动态出字段，而不是把六种存储的字段全列出来：
 * 服务端把 `StorageConfigInfo` 建模成判别联合，每种类型只接受自己的字段
 * （见 `StorageDtos`），表单跟着这个结构走，才能保证提交上去的组合是合法的。
 * 切换类型时构造新对象而不是就地删字段，避免残留上一个类型的属性。
 *
 * <p><b>两条不能违反的约定</b>（违反的后果是静默改坏配置，而不是报错）：
 *
 * <ol>
 *   <li><b>外部传入的 `modelValue` 必须能进入表单。</b>组件内部维护一份可编辑副本，
 *       如果只在创建时读一次 `props`，那么第二次打开对话框（编辑）时表单停留
 *       在上一次的值上，保存就会把 A 类型改写成 B 类型。这里用
 *       {@link watch} 同步，并用序列化快照区分「外部改了」与「自己刚发出去的」
 *       ——与 `PropertiesEditor` 用同一套办法。
 *   <li><b>不认识的字段必须原样带回。</b>服务端将来给某个存储类型加字段时，
 *       控制台的表单没有对应控件；如果 `build()` 只输出自己的已知字段，
 *       一次「只改了个名字」的保存会把这些字段抹掉。因此这里记住原始对象里
 *       表单覆盖不到的部分并一起提交。
 * </ol>
 */

/**
 * 所有子类型共有的字段。
 *
 * <p>`storageName` 不在这里：它指向的「具名存储」配置组（`lakehouse.rest.storage.<厂商>.storages`）
 * 已经随 v3 一起删掉，字段本身只是 DTO 上一个不参与任何判定的标签。
 * 表单不再给它控件，`build()` 也会把它删掉——留着一个没有含义的输入框，
 * 用户会以为「填了它就能不填密钥」。
 */
const COMMON_KEYS = ['storageType', 'allowedLocations', 'authMethod', 'storageVendor', 'credentialSource']

/**
 * 静态凭据的字段名，以及哪些存储类型有这对字段。
 *
 * <p>它们是服务端 `StorageConfigInfo` 的扩展字段（规格里没有「用户填 AK/SK」的位置），
 * 语义与普通字段不同：`secretAccessKey` 只写不读，服务端从不回显，
 * 因此这里单独处理，不走下面 `BASIC_FIELDS` / `ADVANCED_FIELDS` 那套「空值即删除」
 * 的通用规则——对它来说「空」的含义是「保持不变」，见 `build()` 的说明。
 */
const STATIC_CREDENTIAL_KEYS = ['accessKeyId', 'secretAccessKey']

/**
 * 与服务端 {@code StorageConfigs.MASKED} 必须逐字相同的哨兵值。
 *
 * <p>两边各写一份字面量而不是共用常量：这个仓库没有跨 Java/JS 的构建期常量通道，
 * 而它出现在**协议**上（对外响应里就是这个字符串，客户端照抄即对），
 * 所以它更像一个 wire 值，不是内部枚举。改的时候两边一起改，用例会盯着服务端那一侧。
 */
const MASKED_ACCESS_KEY_ID = '******'

const STATIC_CREDENTIAL_TYPES = ['S3', 'OBS', 'OSS', 'COS']

/**
 * 服务端**会打码回显**的身份字段（回的是 {@link MASKED_ACCESS_KEY_ID}）。
 *
 * <p>它们不能灌进输入框（用户会把星号当成真值继续编辑），但「沿用库里的那一份」
 * 必须能被表达出来——省略它只等于「保持不变」，而改成「换密钥、ID 不动」时
 * 省略会变成「有密钥没 ID」，服务端只能拒。哨兵是唯一能表达这件事的取值。
 */
const MASKED_KEYS = ['accessKeyId', 'clientId']

/**
 * 服务端**从不回显**的字段：留空即保持，永不下发星号。
 *
 * <p>与 {@link MASKED_KEYS} 分开的理由是它们的空值语义不同：这里的「空」只能读成
 * 「我没动它」（想清除必须显式给空串，服务端另有分支），因此表单里也不放
 * 「移除」这种动作——删掉一份服务账号 JSON 的正确做法是换一种方式。
 */
const WRITE_ONLY_KEYS = ['secretAccessKey', 'clientSecret', 'serviceAccountJson']

/**
 * 各存储类型的字段，按「要不要在创建时就决定」分成两张表。
 *
 * <p><b>基本字段</b>：每次建 catalog 都要做的决定，不填服务端就落不了地
 * （仓库定位靠它们）。留在主表单里平铺。
 *
 * <p><b>高级字段</b>：只有特定场景才需要动、多数人留空也正确的。收进
 * 「存储高级参数」折叠区，默认收起。
 *
 * <p><b>为什么拆成两张表，而不是给字段加一个 `advanced: true` 标记</b>：
 * 拆表让「哪些进折叠区」这件事在数据里就看得见，而不是散在模板的 `v-if` 里；
 * 更重要的是，`build()` 读的是下面 `fields` 这个**合并后**的视图，
 * 因此它完全不知道自己被分了层——「折叠只改变可见性、绝不改变提交内容」
 * 这条约束于是由结构保证，不靠自觉。
 *
 * <p>分层的判据只有一条：<b>不填就跑不起来的留在外面，其余收进去</b>。
 * 收进去的不等于不重要——`roleArn` 是另一条取密钥的路径，它被收起是因为
 * 跨账户访问在本部署里是少数场景。
 *
 * <p>`group` 只是折叠区里的分组归属（`null` 表示不分组）。S3 有 10 项、
 * 其中 6 项同属「STS 与角色」，分组能把这层语义显出来；其余类型只有 1–3 项，
 * 不为了整齐硬造只有一个成员的分组。
 */
const BASIC_FIELDS = {
  S3: [
    { key: 'region', label: 'region', placeholder: 'us-east-1' },
    { key: 'endpoint', label: 'endpoint', placeholder: 'https://s3.us-east-1.amazonaws.com' },
  ],
  GCS: [],
  AZURE: [
    {
      key: 'tenantId',
      label: 'tenantId',
      placeholder: '00000000-0000-0000-0000-000000000000',
      method: 'principal',
      hint: '身份的一部分，不是位置参数：服务端换 AAD token 要用它。',
    },
  ],
  OBS: [
    { key: 'endpoint', label: 'endpoint', placeholder: 'obs.cn-north-4.myhuaweicloud.com' },
  ],
  OSS: [
    { key: 'endpoint', label: 'endpoint', placeholder: 'oss-cn-hangzhou.aliyuncs.com' },
  ],
  COS: [
    { key: 'endpoint', label: 'endpoint', placeholder: 'cos.ap-guangzhou.myqcloud.com' },
    { key: 'bucketRegion', label: 'bucketRegion', placeholder: 'ap-guangzhou' },
  ],
  FILE: [],
}

/**
 * 折叠区里的字段（见 `BASIC_FIELDS` 的说明）。
 *
 * <p>OBS / OSS 各只有 `stsUnavailable`：这是本工程的扩展类型，字段刻意保持最小
 * （服务端 `StorageDtos` 的说明里写了为什么不给它们 `region`——两家云的
 * FileIO 配置面都没有这一项，区域含在 endpoint 里）。
 *
 * <p>`FILE` 是空数组：本地文件系统没有凭据概念，折叠区整个不出现。
 * 判据是「当前类型有没有高级字段」，不是「类型是不是 S3」——服务端以后
 * 给某个类型加字段，这里加上就会自动出现。
 */
const ADVANCED_FIELDS = {
  S3: [
    {
      key: 'roleArn',
      label: 'roleArn',
      method: 'role',
      placeholder: 'arn:aws:iam::123456789012:role/lakehouse',
      group: 'STS 与角色',
      hint: '角色由服务端扮演：填了它就必须同时给一对 AK/SK，那对钥匙只用来签 AssumeRole，'
        + '不会转发给引擎。想只用一把长期密钥，就清空 roleArn。',
    },
    { key: 'externalId', label: 'externalId', method: 'role', group: 'STS 与角色' },
    { key: 'userArn', label: 'userArn', method: 'role', group: 'STS 与角色' },
    { key: 'stsEndpoint', label: 'stsEndpoint', method: 'role', placeholder: '可选，STS 端点', group: 'STS 与角色' },
    { key: 'endpointInternal', label: 'endpointInternal', placeholder: '可选，内网端点', group: 'STS 与角色' },
    { key: 'stsUnavailable', label: 'stsUnavailable', type: 'bool', group: 'STS 与角色' },
    {
      key: 'noInlinePolicy',
      label: 'noInlinePolicy',
      type: 'bool',
      group: 'STS 与角色',
      hint: '只给「不接受 inline session policy」的 S3 兼容存储（VAST 等，收到 Policy 会回 501）。'
        + '打开后服务端签发时不带 policy，票的作用域退回角色自身权限——换来能跑，代价是无法按表收窄。',
    },
    { key: 'pathStyleAccess', label: 'pathStyleAccess', type: 'bool', group: '访问方式' },
    { key: 'kmsUnavailable', label: 'kmsUnavailable', type: 'bool', group: 'KMS 与加密' },
    { key: 'encryptionKeys', label: 'encryptionKeys', type: 'list', placeholder: 'KMS 密钥 ARN', group: 'KMS 与加密' },
    { key: 'decryptionKeys', label: 'decryptionKeys', type: 'list', placeholder: 'KMS 密钥 ARN', group: 'KMS 与加密' },
  ],
  GCS: [
    { key: 'gcsServiceAccount', label: 'gcsServiceAccount', placeholder: '服务账号邮箱' },
    {
      key: 'serviceAccountJson',
      label: 'serviceAccountJson',
      secret: true,
      method: 'serviceAccount',
      placeholder: '{ "type": "service_account", "client_email": "...", "private_key": "..." }',
      hint: '整份密钥 JSON。服务端只回星号，留空即沿用已保存的那一份；'
        + '它同时是签发 downscoped token 的源身份，改它等于换一个身份换票。',
    },
  ],
  AZURE: [
    {
      key: 'clientId',
      label: 'clientId',
      method: 'principal',
      placeholder: '服务主体（应用）的 client id',
      hint: '服务端会打码回显；留空即沿用已保存的那一个。',
    },
    {
      key: 'clientSecret',
      label: 'clientSecret',
      secret: true,
      method: 'principal',
      placeholder: '密钥值（只写不读）',
      hint: '只在设置时提交，服务端从不回显。留空即保持。',
    },
    { key: 'authority', label: 'authority', placeholder: '可选，默认 login.microsoftonline.com' },
    { key: 'scope', label: 'scope', placeholder: '可选，默认 https://storage.azure.com/.default' },
    { key: 'multiTenantAppName', label: 'multiTenantAppName' },
    { key: 'consentUrl', label: 'consentUrl' },
    { key: 'hierarchical', label: 'hierarchical', type: 'bool' },
  ],
  OBS: [
    { key: 'domainId', label: 'domainId', method: 'agency', placeholder: '委托方账号 ID（32 位十六进制）' },
    { key: 'agencyName', label: 'agencyName', method: 'agency', placeholder: '例如 lakehouse-reader' },
    { key: 'stsUnavailable', label: 'stsUnavailable', type: 'bool' },
  ],
  OSS: [
    {
      key: 'roleArn',
      label: 'roleArn',
      method: 'ramRole',
      placeholder: 'acs:ram::1234567890123456:role/lakehouse',
      hint: '填了它就同时需要一对 AK/SK —— 阿里云 STS 必须由调用方签名，那对钥匙就是签名身份，'
        + '不是发给引擎的数据面凭据。',
    },
    {
      key: 'stsEndpoint',
      label: 'stsEndpoint',
      method: 'ramRole',
      placeholder: '可选，默认 sts.aliyuncs.com',
    },
    { key: 'stsUnavailable', label: 'stsUnavailable', type: 'bool' },
  ],
  COS: [
    { key: 'roleArn', label: 'roleArn', method: 'cam', placeholder: 'qcs::cam::uin/12345678:roleName/lakehouse-reader' },
    {
      key: 'appId',
      label: 'appId',
      placeholder: '1250000000（留空则不校验桶名）',
      hint: '不是下发键：COS 的 appId 是桶名的一部分（cosn://<bucket>-<appid>/）'
        + '。填了会在保存时校验位置里的桶名确实以它结尾。',
    },
    {
      key: 'useHttps',
      label: 'useHttps',
      type: 'bool',
      default: true,
      hint: 'COSN 自己的缺省是不走 HTTPS（fs.cosn.useHttps=false）。'
        + '这里默认打开；只有私有化部署的 COS 兼容实现只能走 HTTP 时才关掉。',
    },
    { key: 'stsUnavailable', label: 'stsUnavailable', type: 'bool' },
  ],
  FILE: [],
}

/** 本控制台认识的存储类型（基本表与高级表覆盖到的并集）。 */
const KNOWN_TYPES = new Set([...Object.keys(BASIC_FIELDS), ...Object.keys(ADVANCED_FIELDS)])

/**
 * 某个类型的全部字段，按「基本在前、高级在后」。
 *
 * <p>顺序有意义：`build()` 顺着它写 `config`，报文里的键序因此与界面一致，
 * 排查时对着表单和请求体可以一一对应。
 */
function fieldsOf(type) {
  return [...(BASIC_FIELDS[type] || []), ...(ADVANCED_FIELDS[type] || [])]
}

/**
 * 各类型允许的位置前缀。
 *
 * <p>用于拦「类型选 S3、位置填 file:///...」这类组合：两者各自都合法，
 * 拼在一起服务端只有到真正读写时才会失败，而那时错误已经离操作现场很远了。
 */
const LOCATION_SCHEMES = {
  S3: ['s3://', 's3a://'],
  GCS: ['gs://'],
  AZURE: ['abfss://', 'abfs://', 'wasbs://'],
  OBS: ['obs://'],
  OSS: ['oss://'],
  COS: ['cosn://'],
  FILE: ['file://', 'file:/', '/'],
}

const props = defineProps({
  modelValue: { type: Object, default: () => ({}) },
  /** 全部存储类型取值（服务端元数据） */
  storageTypes: { type: Array, default: () => ['S3', 'GCS', 'AZURE', 'OBS', 'OSS', 'COS', 'FILE'] },
  /** 本部署实际支持的存储类型 */
  supportedTypes: { type: Array, default: () => [] },
  /**
   * 本部署能否保存静态凭据（服务端是否配了加密密钥）。
   *
   * <p>默认 false 而不是 true：读不到元数据时（服务端旧版本、或连接未就绪）
   * 乐观地放开输入，只会让用户填完再吃一个服务端 400。
   */
  staticCredentialsEnabled: { type: Boolean, default: false },
  capabilities: Object,
  editing: Boolean,
})

const emit = defineEmits(['update:modelValue'])

/** 表单不认识、但要原样带回服务端的字段。 */
const carried = ref({})

/**
 * 服务端返回的 accessKeyId：**已保存时它是打码值 {@code ******}**，不是真值。
 *
 * <p>因此它只用来回答两个问题——「有没有已保存的凭据」与「保存时要不要发哨兵」，
 * 绝不能当作用户可以编辑的值（灌进输入框那一步已经在做区分）。
 */
const storedAccessKeyId = ref('')

/** 库中已保存的**其余**打码身份值（`clientId` 这类，键 → 打码串或空）。 */
const storedMaskedValues = ref({})

/** 库中已保存的只写字段（值永远拿不到，只记「有没有」，用来解释「留空即保持」）。 */
const storedSecrets = ref({})

const form = reactive({
  storageType: '',
  allowedLocations: [],
  extras: {},
  accessKeyId: '',
  secretAccessKey: '',
  /** 显式移除已保存的静态凭据（勾上则提交一对空串，见 build()）。 */
  removeCredentials: false,
})

const vendor = ref('')
const method = ref('')
const source = ref('')
const region = ref('')
const internal = ref(false)
const custom = ref(false)
const rotating = ref(false)
const legacy = ref(false)
let initial = ''
const compatible = computed(() => form.storageType === 'S3' && vendor.value !== 'AWS')
const selectedType = computed(() => compatible.value ? 'COMPAT' : form.storageType)
const methods = computed(() => availableMethods(props.capabilities, form.storageType, compatible.value))
const selected = computed(() => methods.value.find(m => m.authMethod === method.value))
const isRole = computed(() => method.value === 'ASSUME_ROLE')
const platformIdentity = computed(() => source.value === 'WORKLOAD_IDENTITY'
  || ['CAM_ROLE', 'OBS_AGENCY', 'MANAGED_IDENTITY', 'WORKLOAD_IDENTITY'].includes(method.value))
const saved = computed(() => Boolean(storedAccessKeyId.value || storedMaskedValues.value.clientId || storedSecrets.value.serviceAccountJson))
const scheme = computed(() => LOCATION_SCHEMES[form.storageType]?.[0])
const labels = { domainId: '委托方账号 ID', agencyName: '委托名称', roleArn: '角色 ARN', externalId: '外部 ID', tenantId: '租户 ID', clientId: '客户端 ID',
  clientSecret: '客户端密钥', serviceAccountJson: '服务账号 JSON', pathStyleAccess: '访问方式',
  appId: '应用 ID', useHttps: '使用 HTTPS', noInlinePolicy: '禁用会话策略', stsEndpoint: 'STS 服务端点' }
const activeMethod = computed(() => ({
  CAM_ROLE: 'cam', OBS_AGENCY: 'agency', ACCESS_KEY: 'static', ASSUME_ROLE: form.storageType === 'OSS' ? 'ramRole' : 'role',
  SERVICE_PRINCIPAL: 'principal', SERVICE_ACCOUNT: 'serviceAccount', NONE: 'none',
}[method.value]))
const supportsStaticCredentials = computed(() => STATIC_CREDENTIAL_TYPES.includes(form.storageType)
  && (method.value === 'ACCESS_KEY' || (isRole.value && source.value === 'ACCESS_KEY')))
const keyLabels = computed(() => {
  const pair = { COS: ['SecretId','SecretKey'], OBS: ['访问密钥（AK）','秘密密钥（SK）'],
    OSS: ['AccessKey ID','AccessKey Secret'] }[form.storageType] || ['访问密钥 ID','访问密钥']
  return pair.map(key => (isRole.value ? '签名' : '') + key)
})
function parts(uri) {
  return locationParts(uri, scheme.value || '')
}
function locationInput(index, value, path) {
  const old = parts(form.allowedLocations[index])
  if (value.includes('://')) form.allowedLocations[index] = value.trim()
  else form.allowedLocations[index] = old.prefix + (path ? old.bucket : value) + '/' + (path ? value : old.path)
}
function updateEndpoint() {
  if (!custom.value) form.extras.endpoint = endpointFor(form.storageType, region.value, internal.value)
}
function defaultSource() {
  const choices = selected.value?.credentialSources || []
  return isRole.value && choices.length === 1 ? choices[0] : ''
}
async function confirmChange() {
  if (!props.editing) return true
  try {
    await ElMessageBox.confirm('切换后需重新填写凭据。保存后才会替换现有配置。', '确认切换', { type: 'warning' })
    return true
  } catch { return false }
}
function clearCredentials() {
  form.accessKeyId = form.secretAccessKey = storedAccessKeyId.value = ''
  storedSecrets.value = {}
  storedMaskedValues.value = {}
  for (const key of [...authKeys, 'stsEndpoint']) form.extras[key] = ''
  form.extras.noInlinePolicy = false
  rotating.value = legacy.value = advancedOpen.value = false
}
async function changeMethod(id) {
  if (!await confirmChange()) return
  clearCredentials()
  method.value = id
  source.value = defaultSource()
  if (source.value === 'WORKLOAD_IDENTITY' || ['CAM_ROLE', 'OBS_AGENCY'].includes(id)) {
    custom.value = false
    updateEndpoint()
  }
}
async function changeSource(id) {
  if (!await confirmChange()) return
  const { roleArn, externalId } = form.extras
  clearCredentials()
  Object.assign(form.extras, { roleArn, externalId })
  source.value = id
  if (id === 'WORKLOAD_IDENTITY') {
    custom.value = false
    updateEndpoint()
  }
}

/**
 * 「按现在这样填，保存后凭据从哪来」——问服务端，前端不算。
 *
 * <p>输入用 `props.modelValue`（也就是 `build()` 已经发出去的那一份），而不是再调一次
 * `build()`：两者应当相同，而一旦不同，说明「预览的输入」与「真正提交的东西」
 * 是两条路——那正是这类预览最容易出的错。
 */
const { preview: credentialDraft } = useCredentialPreview(() => props.modelValue)

/**
 * 把服务端的判定翻成标签与一句说明。`null` 表示「没有可靠的判定」——那时整条不显示，
 * 而不是显示一个「不下发」：把「不知道」写成某一档，是在替服务端下一个它没下的结论。
 */
const credentialPreview = computed(() => {
  if (!credentialDraft.value?.mode) return null
  return {
    ...credentialSourceInfo(credentialDraft.value.mode),
    mode: credentialDraft.value.mode,
    detail: credentialDraft.value.detail || '',
  }
})

/** 表单覆盖的键集合（按类型不同）。两张字段表都要算进来，否则分层会让字段被当成「不认识」。 */
function knownKeys(type) {
  const keys = new Set([...COMMON_KEYS, ...fieldsOf(type).map((field) => field.key)])
  if (STATIC_CREDENTIAL_TYPES.includes(type)) {
    STATIC_CREDENTIAL_KEYS.forEach((key) => keys.add(key))
  }
  return keys
}

/** 服务端返回的类型不在本控制台的类型表里时，保留原值并提示。 */
const unknownType = computed(() => {
  const type = form.storageType
  if (!type) return ''
  return KNOWN_TYPES.has(type) ? '' : type
})

function collectExtras(source, type) {
  const extras = {}
  for (const field of fieldsOf(type)) {
    if (MASKED_KEYS.includes(field.key) || WRITE_ONLY_KEYS.includes(field.key)) {
      // 这两类值一律不进输入框：打码值灌进去会被当成真值继续编辑，
      // 只写字段则根本不回显。库里有没有，记在 stored* 那两份 map 里。
      extras[field.key] = ''
      continue
    }
    const value = source[field.key]
    if (field.type === 'bool') {
      // 布尔字段可以带 `default`（见 COS 的 useHttps）。字段缺省时灌入的是那个默认值，
      // 而不是 false——否则「服务端默认 true」会在打开表单后被改写成 false。
      extras[field.key] = value === undefined || value === null
        ? Boolean(field.default)
        : Boolean(value)
    } else if (field.type === 'list') {
      extras[field.key] = Array.isArray(value) ? value.map((item) => String(item ?? '')) : []
    } else {
      extras[field.key] = value ?? ''
    }
  }
  return extras
}

function splitCarried(source, type) {
  const known = knownKeys(type)
  const rest = {}
  for (const [key, value] of Object.entries(source || {})) {
    if (!known.has(key)) {
      rest[key] = value
    }
  }
  return rest
}

function defaultType() {
  return props.supportedTypes[0] || 'FILE'
}

/**
 * 把外部对象灌进表单。
 *
 * <p>类型只认「外部给了什么」；没给才退回本部署支持的第一个类型。
 * 这里不做「不在 supportedTypes 里就纠正」的处理：那会把一份服务端认可、
 * 只是本控制台不支持编辑的配置改坏。
 */
function adopt(config) {
  const next = config || {}
  const type = next.storageType || defaultType()
  form.storageType = type
  legacy.value = props.editing && type !== 'FILE' && !next.authMethod
  vendor.value = next.storageVendor || (type === 'S3' ? (next.endpoint && !next.endpoint.includes('.amazonaws.com') ? 'OTHER' : 'AWS') : type)
  method.value = inferMethod(next) || (props.editing ? '' : soleMethod(methods.value))
  source.value = next.credentialSource || (isRole.value && next.accessKeyId ? 'ACCESS_KEY' : defaultSource())
  rotating.value = false
  region.value = next.region || next.bucketRegion || next.endpoint?.match(/^(?:oss-|obs\.)([a-z0-9-]+?)(?:-internal)?\./)?.[1] || ''
  internal.value = Boolean(next.endpoint?.includes('-internal.'))
  custom.value = compatible.value || Boolean(next.endpoint && next.endpoint !== endpointFor(type, region.value, internal.value))
  form.allowedLocations = [...(next.allowedLocations || [])]
  if (!form.allowedLocations.length) form.allowedLocations.push('')
  form.extras = collectExtras(next, type)
  if (region.value && !custom.value) updateEndpoint()
  // 两个字段都不回显真值：AK ID 回来的是打码值 ******，密钥则根本不出现。
  // 已保存的那一份记在 storedAccessKeyId（只用来回答「有/无」并给 build() 提供哨兵），
  // 输入框一律留空——把星号灌进去会被当成真值继续编辑，而服务端只认「原样回传的星号」，
  // 改一个字符就变成一把不存在的钥匙。
  const credentialTypes = STATIC_CREDENTIAL_TYPES.includes(type)
  storedAccessKeyId.value = credentialTypes ? (next.accessKeyId || '') : ''
  storedMaskedValues.value = {}
  storedSecrets.value = {}
  for (const field of fieldsOf(type)) {
    if (MASKED_KEYS.includes(field.key) && field.key !== 'accessKeyId') {
      storedMaskedValues.value[field.key] = next[field.key] || ''
    }
    if (WRITE_ONLY_KEYS.includes(field.key) && field.key !== 'secretAccessKey') {
      // 有的类型回星号（GCS 的服务账号 JSON）、有的回 null（Azure 的密钥），
      // 「非空」两种都算「库里有一份」，而值本身从不进表单
      storedSecrets.value[field.key] = Boolean(next[field.key])
    }
  }
  form.accessKeyId = ''
  form.secretAccessKey = ''
  form.removeCredentials = false
  carried.value = splitCarried(next, type)
  // 换了一份配置（打开对话框、切到另一个 catalog）就回到收起态：
  // 这是「默认收起」在组件不重建时也能成立的地方。它不监听 form 自身的变化，
  // 因此用户手动展开后不会被打断——那条路径上的变化都被 lastEmitted 挡在 watch 外面。
  advancedOpen.value = false
  initial = snapshot(build())
}

/**
 * 基本字段（主表单平铺）与高级字段（折叠区）。
 *
 * <p>`fields` 是两者的合并视图，<b>只给 `build()` 用</b>，刻意不暴露给模板：
 * 模板要的是「分区的两半」，给它合并后的整体就无从判断哪一半该进折叠区了。
 */
/**
 * 按当前方式筛掉不属于它的字段。
 *
 * <p>筛在**渲染层之上、build() 之下**是刻意的：`fields`（合并视图）只剩当前方式的字段，
 * 因此从「IAM 角色」切到「静态密钥」时，`roleArn` 会在下一次 build 里被删掉——
 * 否则保存下去的是一份「roleArn 还在、密钥倒是换了」的配置，界面上又看不出来。
 */
function visibleForMethod(list) {
  // 一个字段只属于一种方式：需要「两种方式共用某个字段」时它就不该按方式过滤
  // （`region` / `endpoint` 这类就是这样，它们没有 `method`）。
  // 写成数组会让字段表的字面量里出现 `]`，而 `verify-console.py` 第 14 组是
  // 按 `[` … `]` 切块的——那边的正则会在第一个 `]` 处收尾，静默只读到第一项。
  return list.filter((field) => !field.method || field.method === activeMethod.value)
}

const basicFields = computed(() => visibleForMethod(BASIC_FIELDS[form.storageType] || []))
const authKeys = ['domainId', 'agencyName', 'roleArn', 'externalId', 'tenantId', 'clientId', 'clientSecret', 'serviceAccountJson']
const allFields = computed(() => [...basicFields.value, ...visibleForMethod(ADVANCED_FIELDS[form.storageType] || [])])
const authFields = computed(() => allFields.value.filter(f => authKeys.includes(f.key)))
const advancedFields = computed(() => allFields.value.filter(f =>
  (method.value !== 'CAM_ROLE' && ['pathStyleAccess', 'appId', 'useHttps'].includes(f.key))
  || (isRole.value && (f.key === 'noInlinePolicy' || (f.key === 'stsEndpoint' && source.value !== 'WORKLOAD_IDENTITY')))))
const fields = computed(() => [...basicFields.value, ...authFields.value.filter(f => !basicFields.value.includes(f)), ...advancedFields.value])

/**
 * 折叠区是否展开。
 *
 * <p>初始恒为 `false`，且<b>不由「是否有值」反推</b>：一旦写成「有值就展开」，
 * 编辑一个别人建的 catalog 时它每次都会弹开，用户刚收起它这件事被忽略。
 * 「我收起来了它自己又开」比「我得多点一下」糟得多。
 */
const advancedOpen = ref(false)

/** 分组的下限：少于 6 项不分组（理由见 `ADVANCED_FIELDS` 的说明）。 */
const GROUP_THRESHOLD = 6

/** 折叠区内的分组；不分组时返回一个无名组，模板因此只有一套渲染路径。 */
const advancedGroups = computed(() => {
  const list = advancedFields.value
  if (list.length < GROUP_THRESHOLD) {
    return [{ name: '', fields: list }]
  }
  const groups = []
  for (const field of list) {
    const name = field.group || ''
    const last = groups[groups.length - 1]
    if (last && last.name === name) {
      last.fields.push(field)
    } else {
      groups.push({ name, fields: [field] })
    }
  }
  return groups
})

/**
 * 已填的高级项（键名）。
 *
 * <p>判定与 `build()` 的落盘规则一一对应：文本与列表按「有非空项」计，
 * 布尔<b>只在打开时</b>计。`false` 是默认值，把它算成「已填」会让每一份 S3
 * 配置都显示「已填 3 项」，计数随即失去意义。
 */
const filledAdvancedKeys = computed(() => advancedFields.value
  .filter((field) => {
    const value = form.extras[field.key]
    if (field.type === 'bool') {
      // 带默认值的布尔项：与默认值相同就是「没动过」，不算已填；
      // 否则 useHttps 会在每一份 COS 配置上都显示「已填 1 项」，计数随即失去意义
      return field.default !== undefined ? Boolean(value) !== field.default : value === true
    }
    if (field.type === 'list') return (value || []).some((item) => String(item ?? '').trim() !== '')
    return String(value ?? '').trim() !== ''
  })
  .map((field) => field.key))

/** 折叠头上的计数徽标。收起时它是「这里有东西」的唯一线索。 */
const advancedBadge = computed(() => (filledAdvancedKeys.value.length
  ? `已填 ${filledAdvancedKeys.value.length} 项`
  : '未填写'))

const carriedKeys = computed(() => Object.keys(carried.value).filter(k => carried.value[k] != null))

const locationPlaceholder = computed(() => ({
  S3: 's3://bucket/prefix',
  GCS: 'gs://bucket/prefix',
  AZURE: 'abfss://container@account.dfs.core.windows.net/path',
  OBS: 'obs://bucket/prefix',
  OSS: 'oss://bucket/prefix',
  COS: 'cosn://bucket-1250000000/prefix',
  FILE: 'file:///data/warehouse',
}[form.storageType] || '存储位置 URI'))

/** 切换类型：只保留该类型的字段，避免把上一个类型的属性带到新配置里。 */
/** 按钮的排列顺序（原型的排法），与 `storageTypes` 里枚举的定义顺序不是一回事。 */
const orderedTypes = computed(() => {
  const ordered = sortStorageTypes(props.storageTypes).filter(t => t !== 'COS')
  if (props.storageTypes.includes('COS')) {
    const azure = ordered.indexOf('AZURE')
    ordered.splice(azure === -1 ? ordered.length : azure, 0, 'COS')
  }
  return ordered.flatMap(t => t === 'S3' ? ['S3', 'COMPAT'] : [t])
})
function isUnsupported(type) {
  if (type === 'COMPAT') return isUnsupported('S3')
  return isUnsupportedStorageType(type, props.supportedTypes)
}
async function selectType(type) {
  if (isUnsupported(type) || selectedType.value === type || !await confirmChange()) return
  resetType(type === 'COMPAT' ? 'S3' : type, type === 'COMPAT' ? 'MINIO' : type === 'S3' ? 'AWS' : type)
}
async function changeVendor(id) {
  if (id !== vendor.value && await confirmChange()) resetType('S3', id)
}
function resetType(type, id) {
  const baseline = initial
  adopt({ storageType: type, storageVendor: id, ...(type === 'S3' && id !== 'AWS' ? { region: 'us-east-1', pathStyleAccess: true } : {}) })
  initial = baseline
  legacy.value = false
  method.value = soleMethod(methods.value)
  source.value = defaultSource()
  push()
}

function removeLocation(index) {
  form.allowedLocations.splice(index, 1)
  push()
}

/**
 * 收敛成服务端要的形状：丢掉空串与空数组，布尔值原样带上。
 *
 * <p><b>静态凭据的三个分支对应服务端的三种语义</b>（见服务端 `StorageConfigs`
 * 的 `mergeStaticCredentials`）：都填 = 设置、都为空串 = 清除、都不出现 = 保持不变。
 * 因此这里空值不是「删除字段」那么简单——对密钥来说删掉字段意味着「保持」，
 * 想清除必须显式提交一对空串，这也是「移除」要单独一个按钮而不是「清空输入框」的原因：
 * 一个空的输入框同时可能是「我没动它」和「我要删掉它」，UI 上必须分得开。
 */
function build() {
  // 先铺开表单覆盖不到的字段，再覆盖已知键——顺序不能反，否则已知键会被旧值盖回
  const config = { ...carried.value }
  for (const key of ['encryptionKeys','decryptionKeys','kmsUnavailable','userArn','gcsServiceAccount','hierarchical','multiTenantAppName','consentUrl']) {
    const value = form.extras[key]
    if (platformIdentity.value && ['gcsServiceAccount', 'multiTenantAppName', 'consentUrl'].includes(key)) continue
    if (Array.isArray(value) ? value.length : value) config[key] = value
  }
  config.storageType = form.storageType
  config.storageVendor = vendor.value
  config.authMethod = method.value || undefined
  if (isRole.value && source.value) config.credentialSource = source.value
  config.allowedLocations = form.allowedLocations.map((item) => (item || '').trim()).filter(Boolean)
  // 「具名存储」那条配置组已经不存在，字段只剩一个标签的含义：编辑一份旧配置时
  // 顺手清掉，别让它在提交体里继续传下去（界面上已经没有它的入口了）
  delete config.storageName
  for (const field of fields.value) {
    const value = form.extras[field.key]
    if (field.type === 'bool') {
      // 等于字段默认值时不写：`useHttps` 的服务端默认是 true，写一个 `true` 进去
      // 会把「服务端以后改默认值」这件事钉死在这一份 catalog 上。
      // 不等于默认值时写——那才是用户真正表达的意思（例如显式关掉 HTTPS）。
      if (field.default !== undefined && Boolean(value) === field.default) {
        delete config[field.key]
      } else {
        config[field.key] = Boolean(value)
      }
    } else if (field.type === 'list') {
      const items = (value || []).map((item) => String(item ?? '').trim()).filter(Boolean)
      if (items.length) {
        config[field.key] = items
      } else {
        delete config[field.key]
      }
    } else if (WRITE_ONLY_KEYS.includes(field.key)) {
      // 只写字段：给了新值才提交，留空即「不提交该字段」= 服务端保持已保存的那一份
      const typed = String(value ?? '').trim()
      if (typed) {
        config[field.key] = typed
      } else {
        delete config[field.key]
      }
    } else if (MASKED_KEYS.includes(field.key)) {
      // 打码字段：用户没改就回传哨兵（否则「换密钥、身份不动」表达不出来）
      const typed = String(value ?? '').trim()
      const stored = storedMaskedValues.value[field.key]
      const out = typed || (stored ? MASKED_ACCESS_KEY_ID : '')
      if (out) {
        config[field.key] = out
      } else {
        delete config[field.key]
      }
    } else if (value !== undefined && value !== null && String(value).trim() !== '') {
      config[field.key] = String(value).trim()
    } else {
      delete config[field.key]
    }
  }

  if (supportsStaticCredentials.value) {
    const typedId = (form.accessKeyId || '').trim()
    const secretAccessKey = (form.secretAccessKey || '').trim()
    // 输入框留空但库里有凭据时回传哨兵，而不是把 accessKeyId 整个省掉。
    // 省略只能表达「两个字段都不改」；用户只想换密钥（ID 不动）时，省略会变成
    // 「有密钥没 ID」，服务端只能拒。哨兵是唯一能表达「ID 沿用库里的、密钥换新的」的值。
    const accessKeyId = form.removeCredentials
      ? ''
      : (typedId || (storedAccessKeyId.value ? MASKED_ACCESS_KEY_ID : ''))
    if (form.removeCredentials) {
      config.accessKeyId = ''
      config.secretAccessKey = ''
    } else {
      if (accessKeyId) {
        config.accessKeyId = accessKeyId
      } else {
        delete config.accessKeyId
      }
      // 密钥留空即「不提交该字段」，服务端会保持库中已保存的那一份
      if (secretAccessKey) {
        config.secretAccessKey = secretAccessKey
      } else {
        delete config.secretAccessKey
      }
    }
  } else {
    STATIC_CREDENTIAL_KEYS.forEach((key) => delete config[key])
  }
  if (form.storageType === 'S3') config.region = region.value || undefined
  if (form.storageType === 'COS') config.bucketRegion = region.value || undefined
  if (storedSecrets.value.serviceAccountJson && !config.serviceAccountJson) config.serviceAccountJson = '******'
  return config
}

function snapshot(value) {
  return JSON.stringify(value ?? {})
}

/** 最近一次由本组件发出的值，用来区分「外部改了」与「回声」。 */
let lastEmitted = ''

function push() {
  const built = build()
  const serialized = snapshot(built)
  if (serialized === lastEmitted) {
    return
  }
  lastEmitted = serialized
  emit('update:modelValue', built)
}

adopt(props.modelValue)
lastEmitted = snapshot(build())

watch(
  () => props.modelValue,
  (next) => {
    // 值与我们刚发出去的一致，说明这次变化是自己的回声，灌回去只会让光标跳位
    if (snapshot(next) === lastEmitted) {
      return
    }
    adopt(next)
    lastEmitted = snapshot(build())
  },
)

watch([form, method, source, region, vendor], push, { deep: true })
watch(methods, () => {
  if ((!props.editing || !legacy.value) && !method.value) {
    method.value = soleMethod(methods.value)
    source.value = defaultSource()
  }
})

/** 由父组件在提交前调用；返回第一条不合规的提示，全部通过时返回空串。 */
function unchanged() {
  return props.editing && initial === snapshot(build())
}
function validate(probe = false) {
  if (!probe && unchanged() && !rotating.value) return ''
  if (legacy.value) return '请先确认历史配置的认证方式'
  if (!selected.value?.enabled) return selected.value?.reason || '请选择可用的认证方式'
  const agencyIssue = camRoleIssue(build()) || obsAgencyIssue(build())
  if (agencyIssue) return agencyIssue
  if (custom.value && !props.capabilities?.customEndpoints) return '当前部署未开放自定义端点'
  if (isRole.value && !selected.value.credentialSources.includes(source.value)) return '请选择签名身份来源'
  if (isRole.value && !form.extras.roleArn?.trim()) return '请填写目标角色 ARN'
  if (regions[form.storageType] && (!region.value || !form.extras.endpoint?.trim())) return '请填写区域和服务端点'
  if (method.value === 'SERVICE_PRINCIPAL' && ((!saved.value && !form.extras.clientId.trim())
    || ((!saved.value || rotating.value) && !form.extras.clientSecret.trim()))) return '请填写客户端 ID 和客户端密钥'
  if (method.value === 'SERVICE_ACCOUNT' && (!saved.value || rotating.value) && !form.extras.serviceAccountJson?.trim()) return '请填写服务账号 JSON'
  if (supportsStaticCredentials.value && (!saved.value || rotating.value) && !form.secretAccessKey.trim()) return '请填写访问密钥'

  if (!form.storageType) return '请选择存储类型'
  const locations = build().allowedLocations
  if (!locations.length) return '至少填写一个允许访问位置'
  const schemes = LOCATION_SCHEMES[form.storageType]
  if (schemes) {
    const bad = locations.find((item) => !schemes.some((scheme) => item.startsWith(scheme)))
    if (bad) {
      return `位置「${bad}」不符合 ${form.storageType} 的写法（应以 ${schemes.join(' 或 ')} 开头）`
    }
  }
  if (form.storageType === 'AZURE' && locations.some(uri => !/^([a-z]+):\/\/[a-z0-9-]+@[a-z0-9]+\.(dfs|blob)\.core\.windows\.net(\/|$)/.test(uri))) return '请填写完整的 Azure 容器与账户地址'
  if (method.value === 'MANAGED_IDENTITY' && (locations.length !== 1
      || !/^abfss:\/\/[a-z0-9-]+@[a-z0-9]+\.dfs\.core\.windows\.net\/[^/]+/.test(locations[0]))) return '托管身份需要一个 abfss:// 容器下的目录'
  if (platformIdentity.value && locations.some(uri => !parts(uri).path)) return '平台身份需要填写已授权的目录前缀'
  if (method.value === 'SERVICE_PRINCIPAL' && !String(form.extras.tenantId || '').trim()) {
    return '请填写 Azure 租户 ID'
  }
  if (scheme.value && form.storageType !== 'FILE' && locations.some(uri => !parts(uri).bucket || /[?#\\\s]/.test(uri))) return '请检查桶名和目录'
  const credentialIssue = validateCredentials()
  if (credentialIssue) return credentialIssue
  return ''
}

/**
 * 静态凭据的前置校验。
 *
 * <p>与服务端规则一致，提前在这里拦一次是因为它们的可发现性太差：
 * 两个字段都不回显真值（AK ID 是 {@code ******}、密钥根本不出现），
 * 用户看不到「服务端手上是什么」；而 `roleArn` 收在折叠区里、与静态凭据隔得很远，
 * 「保存失败」时很难把两者联系到一起。
 *
 * <p>判断「有没有凭据」要同时看输入框与 {@link storedAccessKeyId}：
 * 打码之后，编辑一个已配好的 catalog 时输入框本来就是空的，
 * 只看输入框会把「已存在的凭据」判成「没有」。
 */
function validateCredentials() {
  if (!supportsStaticCredentials.value || form.removeCredentials) return ''
  const accessKeyId = (form.accessKeyId || '').trim()
  const secretAccessKey = (form.secretAccessKey || '').trim()
  const hasCredential = Boolean(accessKeyId || storedAccessKeyId.value)
  // 已保存的那一份能补上 ID，因此「只填密钥」是合法的（换密钥、ID 不动）
  if (secretAccessKey && !hasCredential) {
    return '请填写' + keyLabels.value[0]
  }
  // 打了新 ID 就必须同时给密钥：服务端拿不到旧密钥，无法凑成一对
  if (accessKeyId && !secretAccessKey) {
    return '更换 accessKeyId 时必须同时填写 secretAccessKey（服务端不回显密钥，无法沿用）'
  }
  // 填了 roleArn 就一定需要那对签名钥匙：没有它服务端连 AssumeRole 都发不出去。
  // 这条在 v3 之前是**静默降级**（catalog 建得出来，第一次取票才失败，
  // 错误落在存储的认证失败上），所以这里宁可提前拦一次，措辞直接点名缺什么。
  if (String(form.extras.roleArn || '').trim() && !hasCredential) {
    return '填了 roleArn 就必须同时填写 accessKeyId 与 secretAccessKey：'
      + '那对钥匙是服务端去扮演角色时出示的调用方身份，不是发给引擎的数据面凭据'
  }
  if (accessKeyId && !props.staticCredentialsEnabled) {
    return '本部署未开启凭据加密，请联系管理员'
  }
  return ''
}

defineExpose({ validate, build, unchanged })
</script>

<style scoped>
/* 可重复行的容器、行、按钮文字都走全局基元（.pc-repeat / .pc-repeat-row /
 * .pc-repeat-add），表单栅格走全局 .pc-form。这里只剩本组件自己的东西。 */

.pc-storage-carry {
  margin-top: 4px;
}

/* 字段级说明行跟控件列对齐。
 *
 * 标签挪到左列之后，任何贴在标签列下面的文字都会被读成「对那个字段名的补充说明」，
 * 而这三条说的是**控件里的值**：`roleArn` 与静态凭据并存、本部署没开静态凭据、
 * `noInlinePolicy` 打开之后票的作用域。宽度引全局同一个变量（列宽只有一处定义）。
 *
 * 只挑 `.el-form` 的直接子元素：`TipAlert` 里也有一条 `.pc-field-note`（COS 的三面
 * 差异），那是整段提示的正文，跟着提示走，不该缩进。 */
.pc-storage .el-form > .pc-field-note,
.pc-storage .el-form > .pc-static-disabled-hint {
  padding-left: var(--pc-form-label-w);
}

/* 「保存后凭据来源」预览。故意做得比 `.pc-field-note` 重一点、比 `el-alert` 轻得多：
 * 它回答的是「我这样填会怎样」，是这一页最该被看见的一句话，但不是一个需要处理的告警。
 * 左侧竖线按四档上色，与列表页那一列的颜色同源（都取自 `credentialSource.js` 的 tag）。 */
.pc-cred-preview {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  align-items: baseline;
  margin: -4px 0 14px;
  padding: 6px 10px;
  font-size: 12.5px;
  line-height: 1.65;
  background: var(--pc-surface-2);
  border-left: 2px solid var(--pc-text-dim);
  border-radius: var(--pc-radius);
}

.pc-cred-label {
  font-weight: 600;
  color: var(--pc-text);
}

.pc-cred-detail {
  flex: 1 1 260px;
  color: var(--pc-text-dim);
}

.pc-cred-preview.is-sts {
  border-left-color: var(--el-color-success);
}

.pc-cred-preview.is-relay {
  border-left-color: var(--el-color-warning);
}

.pc-cred-preview.is-invalid {
  border-left-color: var(--el-color-danger);
}

.pc-cred-preview.is-invalid .pc-cred-label {
  color: var(--el-color-danger);
}

.pc-static-disabled-hint {
  margin: 0 0 12px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--pc-text-dim);
}

.pc-static-disabled-hint code {
  padding: 1px 4px;
  background: var(--pc-surface-2);
  border: 1px solid var(--pc-border);
  border-radius: var(--pc-radius);
}
</style>
