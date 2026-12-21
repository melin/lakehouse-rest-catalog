<template>
  <el-button @click="open=true">检索与治理</el-button>
  <el-drawer v-model="open" :title="domain.id+' · 检索与治理'" size="min(760px, 96vw)" destroy-on-close @closed="reset">
    <el-tabs v-model="tab" @tab-change="refresh">
      <el-tab-pane label="知识检索" name="search">
        <div class="bar">
          <el-input v-model="query" placeholder="名称、别名或标识" clearable @keyup.enter="lookup(0)" />
          <el-button type="primary" @click="lookup(0)">检索定义</el-button>
        </div>
        <template v-if="page">
          <p>本次返回 {{ page.hits.length }} 条，共 {{ page.total }} 条。仅展示已生效版本。</p>
          <article v-for="hit in page.hits" :key="hit.ref.key">
            <strong>{{ hit.name }} · v{{ hit.ref.number }}</strong>　{{ hit.ref.key }}
            <el-button v-if="feedback" link type="primary" @click="report(hit)">报告问题</el-button>
            <p>{{ hit.description }}</p>
            <el-checkbox v-if="feedback" :disabled="answered" v-model="cited" :value="hit.ref.key">已引用此定义</el-checkbox>
          </article>
          <TablePager :total="page.total" :page="offset/size+1" :page-size="size"
            @page-change="n=>lookup((n-1)*size)" @size-change="n=>{size=n;lookup(0)}" />
          <div class="bar" v-if="feedback && page.hits.length">
            <el-select v-model="rating" clearable placeholder="可选评价" :disabled="answered">
              <el-option v-for="(label,k) in ratings" :key="k" :value="k" :label="label"/>
            </el-select>
            <el-button :disabled="answered" @click="answer">{{ answered?'已回传':'回传引用结果' }}</el-button>
          </div>
        </template>
      </el-tab-pane>
      <el-tab-pane v-if="manager" label="健康度" name="health">
        <div class="bar">
          <el-input v-model="keyName" placeholder="留空统计全域，或填写定义标识"/>
          <el-input-number v-if="keyName" v-model="version" :min="1" :precision="0"/>
          <el-button @click="refresh">刷新统计</el-button>
        </div>
        <el-descriptions v-if="health" border :column="2">
          <el-descriptions-item label="检索请求">{{ health.searches }}</el-descriptions-item>
          <el-descriptions-item label="命中请求">{{ health.hits }}</el-descriptions-item>
          <el-descriptions-item label="回传率">{{ percent(health.returnRate) }}（{{ health.returned }} 次）</el-descriptions-item>
          <el-descriptions-item label="已回传引用率">{{ percent(health.citationRate) }}（{{ health.cited }} 次）</el-descriptions-item>
          <el-descriptions-item label="评价分布" :span="2">
            <span v-for="(label,k) in ratings" :key="k">{{ label }} {{ health.ratings[k] || 0 }}　</span>
          </el-descriptions-item>
        </el-descriptions>
        <p>回传率以命中请求为分母，引用率仅统计已回传请求。未回传时引用率未知。</p>
      </el-tab-pane>
      <el-tab-pane v-if="manager" label="反馈工单" name="issues">
        <el-empty v-if="!tickets.length" description="暂无可见工单"/>
        <article v-for="t in tickets" :key="t.id">
          <strong>{{ t.report.ref.key }} · v{{ t.report.ref.number }}</strong>　{{ t.reporter }}
          <p>{{ t.report.problem }}</p>
          <p v-for="(entry,i) in t.history" :key="i">{{ time(entry.at) }}　{{ entry.actor }}　{{ steps[entry.decision.step] }}
            {{ entry.decision.assignee }} {{ entry.decision.revision }} {{ entry.decision.reason }}</p>
          <el-button v-for="step in actions[t.history.at(-1).decision.step]" :key="step" @click="decide(t,step)">{{ steps[step] }}</el-button>
        </article>
      </el-tab-pane>
      <el-tab-pane v-if="manager" label="来源运维" name="sources">
        <div class="bar">
          <el-input v-model="source" placeholder="来源标识" @input="status=null"/>
          <el-button @click="refresh">检查来源</el-button>
        </div>
        <template v-if="status">
          <p>最近成功代次 {{ status.generation }}　同步时间 {{ time(status.lastSuccess) }}</p>
          <el-table :data="status.events">
            <el-table-column label="检查时间" width="182"><template #default="{row}">{{ time(row.checkedAt) }}</template></el-table-column>
            <el-table-column prop="action" label="操作或失败原因"/>
            <el-table-column prop="actor" label="主体"/>
            <el-table-column prop="generation" label="代次" width="66"/>
          </el-table>
        </template>
      </el-tab-pane>
    </el-tabs>
  </el-drawer>
</template>

<script setup>
import TablePager from '@/components/TablePager.vue'
import {ref, computed} from 'vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {get, post, describeError} from '@/api/client.js'

const props=defineProps({domain:{type:Object,required:true}})
const size=ref(20)
const id=props.domain.id
const manager=computed(()=>props.domain.rights.includes('MANAGE'))
const feedback=computed(()=>props.domain.rights.includes('FEEDBACK'))
const open=ref(false), tab=ref('search'), query=ref(''), page=ref(), offset=ref(0)
const tickets=ref([]), health=ref(), source=ref(''), status=ref(), keyName=ref(''), version=ref(1)
const answered=ref(false), cited=ref([]), rating=ref()
const ratings={POSITIVE:'正向',NEUTRAL:'中立',NEGATIVE:'负向'}
const steps={OPEN:'新建',ASSIGN:'指派',LINK:'关联修订',VERIFY:'复验',CLOSE:'关闭工单',REOPEN:'重开'}
const actions={OPEN:['ASSIGN'],ASSIGN:['LINK','ASSIGN'],LINK:['VERIFY','ASSIGN'],VERIFY:['CLOSE'],CLOSE:['REOPEN'],REOPEN:['ASSIGN']}
const time=n=>n?new Date(n).toLocaleString():'暂无'
const percent=n=>n==null?'未知':(n*100).toFixed(1)+'%'
const prompt=async label=>(await ElMessageBox.prompt(label,'反馈工单',{inputPattern:/\S/,inputErrorMessage:'请填写内容'})).value.trim()
const run=async fn=>{try{await fn()}catch(e){if(!['cancel','close'].includes(e)) ElMessage.error(describeError(e))}}
let seq=0
function reset(){
  seq++
  page.value=health.value=status.value=null
  tickets.value=[]
  tab.value='search'
}
function lookup(start){
  const n=++seq
  page.value=null
  run(async()=>{
    const result=await post('ontologySearch',{body:{domains:[id],query:query.value,offset:start,limit:size.value}})
    if(n!==seq)return
    page.value=result
    offset.value=start
    cited.value=[]
    rating.value=null
    answered.value=false
  })
}
function report(hit){
  const requestId=page.value.requestId
  run(async()=>{
    const problem=await prompt('请描述口径问题')
    await post('ontologyReport',{params:{id},body:{requestId,ref:hit.ref,problem}})
    ElMessage.success('工单已登记')
  })
}
function answer(){
  const current=page.value
  run(async()=>{
    const citations=current.hits.filter(h=>cited.value.includes(h.ref.key)).map(h=>h.ref)
    await post('ontologyAnswer',{params:{id,request:current.requestId},body:{citations,rating:rating.value||null}})
    if(page.value===current)answered.value=true
  })
}
function refresh(){
  const n=++seq
  health.value=status.value=null
  tickets.value=[]
  run(async()=>{
    if(tab.value==='health'){
      const result=await post('ontologyHealth',{body:{domains:[id],ref:keyName.value?{key:keyName.value,number:version.value}:null}})
      if(n===seq)health.value=result
    }else if(tab.value==='issues'){
      const result=await get('ontologyTickets',{params:{id}})
      if(n===seq)tickets.value=result
    }else if(tab.value==='sources' && source.value){
      const name=source.value
      const result=await get('ontologyStatus',{params:{id,source:name}})
      if(n===seq && name===source.value)status.value=result
    }
  })
}
function decide(ticket,step){
  run(async()=>{
    const body={step}
    if(step==='ASSIGN')body.assignee=await prompt('处理人')
    if(step==='LINK')body.revision=Number(await prompt('已发布的修订版本号'))
    if(step==='VERIFY')body.revision=ticket.history.at(-1).decision.revision
    body.reason=await prompt('处理依据')
    await post('ontologyDecision',{params:{id,ticket:ticket.id},body})
    refresh()
  })
}
</script>

<style scoped>
.bar{display:flex;gap:12px;align-items:center;margin:16px 0}
article{padding:16px 0;border-bottom:1px solid var(--el-border-color);overflow-wrap:anywhere}
p{font-size:14px;color:var(--el-text-color-regular);line-height:1.6}
</style>
