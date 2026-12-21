<template>
  <section class="semantic">
    <header><h2>业务语义</h2>
      <el-select v-model="id" placeholder="选择业务域" @change="switchDomain" style="width:200px">
        <el-option v-for="d in domains" :key="d.id" :value="d.id" :label="d.id" />
      </el-select>
      <el-button @click="create">新建业务域</el-button>
      <template v-if="board">
        <BusinessGovernance :key="board.domain.id" :domain="board.domain"/>
        <span>负责人 {{ board.domain.owner }} · 修订 {{ board.domain.revision }}</span>
        <el-button v-if="can('MANAGE')" @click="delegate">委派权限</el-button>
        <el-button v-if="can('CONTRIBUTE')" type="primary" @click="edit()">新建定义</el-button>
      </template>
    </header>
    <el-empty v-if="!id" description="暂无可访问的业务域，请创建或联系负责人授权" />
    <template v-if="board">
      <header>
        <el-radio-group v-model="history" @change="load">
          <el-radio-button :value="false">当前生效</el-radio-button>
          <el-radio-button v-if="can('CONTRIBUTE') || can('PUBLISH')" :value="true">全部版本与评审</el-radio-button>
        </el-radio-group>
        <el-input v-model="query" clearable placeholder="按标识、名称、别名或描述搜索" @keyup.enter="load" @clear="load" style="width:240px" />
        <el-button @click="load">查询</el-button>
        <el-checkbox v-model="pending">待审 {{ counts.pending }}</el-checkbox>
        <el-checkbox v-model="broken">断链 {{ counts.broken }}</el-checkbox>
        <span>关联表 {{ counts.tables }}</span>
      </header>
      <el-table :data="rows" empty-text="暂无匹配的业务定义">
        <el-table-column type="expand">
          <template #default="{ row }">
            <article>
              <b>业务依赖</b> {{ Object.entries(row.version.pins || {}).map(([k,v])=> k+' v'+v).join('、') || '无' }}
              <b>影响对象</b> {{ (row.impact || []).join('、') || '无' }}
              <p>作者 {{ row.version.author }} · 评审人 {{ row.version.reviewer || '待定' }} · {{ row.version.reason }}</p>
              <div v-for="(value,key) in row.version.definition" :key="key" :class="{changed: row.changes?.includes(key)}">
                {{ labels[key] || key }}　
                <template v-if="row.changes?.includes(key)">{{ reviewDiff(items, row.version)[key] ?? '—' }} → </template>
                {{ value ?? '—' }}
              </div>
            </article>
          </template>
        </el-table-column>
        <el-table-column label="业务定义" min-width="180">
          <template #default="{row}">{{ row.version.definition.name }} · v{{ row.version.number }}<br>{{ row.version.key }}</template>
        </el-table-column>
        <el-table-column label="类型"><template #default="{row}">{{ kinds[row.version.definition.kind] }}</template></el-table-column>
        <el-table-column label="物理绑定" min-width="200">
          <template #default="{row}">{{ row.source?.name }} {{ row.source?.column }}
            <el-button v-if="row.source && row.valid" link type="primary" @click="lineageRef=row.source.name">物理血缘</el-button>
            <el-tag v-if="!row.valid" type="danger">断链</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态"><template #default="{row}">{{ states[row.version.state] }}</template></el-table-column>
        <el-table-column label="操作" fixed="right" min-width="210">
          <template #default="{row}">
            <el-button v-if="!history && row.valid && row.version.definition.aggregate==='PAID_CUSTOMERS'"
              link type="primary" :loading="executing" @click="executeMetric(row.version)">计算上月</el-button>
            <el-button link v-if="can('CONTRIBUTE')" @click="edit(row.version)">修订</el-button>
            <el-button link v-if="can('CONTRIBUTE') && row.version.state==='DRAFT'" @click="act('SUBMIT',row.version)">送审</el-button>
            <el-button link v-if="can('CONTRIBUTE') && row.version.state==='PUBLISHED'" @click="act('ROLLBACK',row.version)">回滚为草稿</el-button>
            <template v-if="can('PUBLISH') && row.version.state==='REVIEW'">
              <el-button link type="primary" @click="act('PUBLISH',row.version)">发布</el-button>
              <el-button link @click="act('RETURN',row.version)">退回</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </template>
    <el-dialog destroy-on-close :model-value="!!metric" title="上月支付客户数" width="min(680px,95vw)" @close="metric=null">
      <template v-if="metric">
        <p>{{ metric.definition.name }} · v{{ metric.metric.number }} · {{ metric.zone }}</p>
        <p>{{ shanghai(metric.start) }} 至 {{ shanghai(metric.end) }}（不含结束日）</p>
        <p v-if="metric.reason">{{ reasons[metric.reason] || '当前无法计算' }}，仅展示定义。</p>
        <el-statistic v-else-if="metric.value != null" title="当前权限内的去重客户数" :value="metric.value" />
        <p>支付成功，排除测试客户和空键，不追溯退款。{{ metric.definition.description }}</p>
        <article v-for="input in metric.inputs" :key="input.tableId">
          <b>{{ input.format }}</b> 快照 {{ input.snapshot }}<br />
          巡检 {{ input.profile }}<br />策略摘要 {{ input.policy }}
        </article>
        <small>执行编号 {{ metric.executionId }}</small>
      </template>
    </el-dialog>
    <el-drawer destroy-on-close :model-value="!!lineageRef" size="75%" :title="'物理血缘 · ' + lineageRef" @close="lineageRef=''">
      <LineagePanel v-if="lineageRef" :key="lineageRef" :table-ref="lineageRef" />
    </el-drawer>
    <el-dialog destroy-on-close v-model="editing" title="保存新版本" width="min(700px,95vw)">
      <el-form label-width="108px">
        <el-form-item label="稳定标识"><el-input v-model="keyName" placeholder="小写英文开头，可含数字、短横线和下划线" /></el-form-item>
        <el-form-item label="定义类型"><el-select v-model="form.kind"><el-option v-for="(v,k) in kinds" :key="k" :value="k" :label="v"/></el-select></el-form-item>
        <el-form-item v-for="k in ['name','description','rule','evidence','grain']" :key="k" :label="labels[k]"><el-input v-model="form[k]" /></el-form-item>
        <el-form-item v-for="k in ['aliases','dependencies']" :key="k" :label="labels[k]">
          <!-- el-select-free-input -->
          <el-select v-model="form[k]" multiple filterable allow-create default-first-option placeholder="输入后按回车，依赖填写已发布的稳定标识"/>
        </el-form-item>
        <el-form-item label="目录前缀"><el-input v-model="prefix"><template #append><el-button @click="lookup">读取资产</el-button></template></el-input></el-form-item>
        <el-form-item label="绑定表">
          <el-select :model-value="form.binding?.tableId" filterable clearable @change="bind">
            <el-option v-for="a in assets" :key="a.tableId" :value="a.tableId" :label="a.name+' · '+(a.unclassified?'未归类':a.domains.join('、'))" />
          </el-select>
        </el-form-item>
        <template v-if="form.binding">
          <el-form-item label="字段 ID"><el-select v-model="form.binding.fieldId" clearable>
            <el-option v-for="(v,k) in fields" :key="k" :value="Number(k)" :label="v+' #'+k"/>
          </el-select></el-form-item>
          <el-form-item label="时间字段"><el-select v-model="form.timeField" clearable>
            <el-option v-for="(v,k) in fields" :key="k" :value="Number(k)" :label="v+' #'+k"/>
          </el-select></el-form-item>
        </template>
        <el-form-item v-for="(values,k) in options" :key="k" :label="labels[k]">
          <el-select v-model="form[k]" clearable><el-option v-for="v in values" :key="v" :value="v"/></el-select>
        </el-form-item>
        <p v-if="form.aggregate==='PAID_CUSTOMERS'">绑定 Iceberg 订单客户键和支付时间。依赖依次为订单到客户的多对一关系、支付状态、测试标志。按上海时区统计上月 SUCCESS 订单的非测试客户。</p>
        <el-form-item v-for="k in ['start','end']" :key="k" :label="labels[k]">
          <el-date-picker v-model="form[k]" type="datetime" value-format="x" clearable/>
        </el-form-item>
      </el-form>
      <template #footer><el-button type="primary" @click="save">保存草稿</el-button></template>
    </el-dialog>
  </section>
</template>

<script setup>
import BusinessGovernance from './BusinessGovernance.vue'
import { summarize, selectItems, reviewDiff } from '@/utils/businessBoard.js'
import { ref, computed, onMounted, defineAsyncComponent } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { get, post, describeError } from '@/api/client.js'
const LineagePanel = defineAsyncComponent(() => import('@/components/lineage/LineagePanel.vue'))
const lineageRef = ref('')
const domains=ref([]), id=ref(''), board=ref(), history=ref(false), pending=ref(false), broken=ref(false), query=ref('')
const form=ref({}), keyName=ref(''), editing=ref(false), assets=ref([]), prefix=ref('')
const kinds={TERM:'术语',ENTITY:'实体',DIMENSION:'维度',METRIC:'指标',RELATION:'关系'}
const states={DRAFT:'草稿',REVIEW:'待审',RETURNED:'已退回',PUBLISHED:'已发布'}
const labels={name:'名称',aliases:'别名',description:'描述',rule:'业务规则',evidence:'依据',grain:'粒度',aggregate:'聚合',dependencies:'依赖',filter:'过滤',cardinality:'基数',start:'生效时间',end:'截止时间',binding:'绑定',timeField:'时间字段',kind:'类型'}
const options=computed(()=>({filter:['IS_NULL','IS_NOT_NULL'],...(form.value.kind==='METRIC'?{aggregate:['COUNT','SUM','AVG','MIN','MAX','PAID_CUSTOMERS']}:{}),...(form.value.kind==='RELATION'?{cardinality:['ONE_TO_ONE','MANY_TO_ONE']}:{})}))
const fields=computed(()=>assets.value.find(a=>a.tableId===form.value.binding?.tableId)?.fields || {})
const items=computed(()=>board.value?.items || [])
const counts = computed(() => summarize(items.value))
const rows = computed(() => selectItems(items.value, pending.value, broken.value))
const can=right=>board.value?.domain.rights.includes(right)
const fail=e=>{if(e!=='cancel' && e!=='close') ElMessage.error(describeError(e))}
const prompt=async label=>(await ElMessageBox.prompt(label,'业务语义')).value?.trim()
const metric=ref(null), executing=ref(false)
const reasons={
  UNSUPPORTED_PLAN:'指标依赖不符合已批准模板',
  DUPLICATE_CUSTOMER:'客户主键重复',
  QUALITY_UNAVAILABLE:'当前快照缺少有效的全量巡检通过记录',
  POLICY_OR_ENGINE_UNAVAILABLE:'当前策略或读取预算不允许完整计算'
}
const shanghai=value=>new Date(value).toLocaleDateString('zh-CN',{timeZone:'Asia/Shanghai'})
async function executeMetric(version){
  const seq=sequence
  executing.value=true
  metric.value=null
  try{
    const result=await post('businessMetric',{params:{id:id.value,key:version.key,number:version.number},body:{}})
    if(seq===sequence)metric.value=result
  }catch(e){fail(e)}finally{executing.value=false}
}
let sequence=0
async function load(){
  metric.value=null
  const seq=++sequence
  lineageRef.value=''
  board.value=null
  pending.value=broken.value=false
  if(!id.value) return
  try{
    const result=await get('businessBoard',{params:{id:id.value,query:{history:history.value,query:query.value}}})
    if(seq===sequence) board.value=result
  }catch(e){fail(e)}
}
function switchDomain(){assets.value=[]; query.value=''; history.value=false; load()}
async function init(selected){
  try{domains.value=await get('businessDomains');id.value=selected || domains.value[0]?.id || '';switchDomain()}catch(e){fail(e)}
}
async function create(){
  try{
    const name=await prompt('业务域标识（小写英文开头）'), owner=await prompt('负责人主体名')
    await post('businessCreate',{body:{id:name,owner}})
    await init(name)
  }catch(e){fail(e)}
}
async function change(body,revision=board.value.domain.revision){
  await post('businessChange',{params:{id:id.value},body:{...body,revision}})
  editing.value=false
  await load()
}
async function delegate(){
  try{
    const principal=await prompt('被委派主体名')
    const current = board.value.grants?.[principal]?.join(',') || '无'
    const value=await prompt('当前权限 '+current+'。填写 READ、FEEDBACK、CONTRIBUTE、PUBLISH、MANAGE，以英文逗号分隔，清空撤销')
    if (value === undefined) return
    await change({action:'GRANT',principal,rights:value?value.split(',').map(s=>s.trim()):[]})
  }catch(e){fail(e)}
}
async function act(action,v){
  try{
    const reason=['PUBLISH','RETURN'].includes(action)?await prompt('请填写审核原因'):null
    await change({action,key:v.key,number:v.number,reason})
  }catch(e){fail(e)}
}
async function lookup(){
  assets.value=[]
  try{ assets.value=await get('businessAssets',{params:{id:id.value,query:{prefix:prefix.value}}}) }catch(e){fail(e)}
}
function bind(id){
  const asset=assets.value.find(a=>a.tableId===id)
  form.value.binding=asset?{catalogId:asset.catalogId,tableId:id}:null
  form.value.timeField=null
}
let editRevision, nextVersion
function edit(v){
  nextVersion=v ? v.number + 1 : 1
  editRevision=board.value.domain.revision
  keyName.value=v?.key || ''
  assets.value=[]
  form.value=JSON.parse(JSON.stringify(v?.definition || {kind:'TERM',aliases:[],dependencies:[]}))
  if (form.value.start) form.value.start=String(form.value.start)
  if (form.value.end) form.value.end=String(form.value.end)
  editing.value=true
}
async function save(){
  try{
    const definition={...form.value}
    for(const key of ['start','end']) definition[key]=definition[key] ? Number(definition[key]) : null
    history.value=true
    await change({action:'SAVE',key:keyName.value,number:nextVersion,definition},editRevision)
  }catch(e){fail(e)}
}
onMounted(async () => {
  await init()
  const params=Object.fromEntries(new URLSearchParams(window.location.search))
  const target=params.domain
  if(target && domains.value.some(d=>d.id===target)){
    id.value=target
    query.value=params.key || ''
    await load()
  }
})
</script>

<style scoped>
.semantic{padding:20px;max-width:1440px;margin:auto}
header{display:flex;gap:14px;align-items:center;flex-wrap:wrap;margin-bottom:20px}
h2{font-size:20px;margin:0}
article{padding:12px 28px;line-height:1.8;overflow-wrap:anywhere}
article b{margin-right:8px}
.changed{background:var(--el-color-warning-light-9);font-weight:600}
</style>
