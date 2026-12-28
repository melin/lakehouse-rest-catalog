// 控制台只负责展示。可用性、授权与签发方式由服务端决定。
export const methodNames = {
  ACCESS_KEY: '访问密钥（Access Key）',
  ASSUME_ROLE: '角色扮演（AssumeRole）',
  SERVICE_PRINCIPAL: '服务主体',
  SERVICE_ACCOUNT: '服务账号 JSON',
  CAM_ROLE: 'CAM 角色（AssumeRole）',
  OBS_AGENCY: 'IAM 委托（Agency）',
  MANAGED_IDENTITY: 'Azure 托管身份',
  WORKLOAD_IDENTITY: 'GKE 工作负载身份',
  NONE: '无需认证',
}
export const vendors = { MINIO: 'MinIO', CEPH: 'Ceph RGW', VAST: 'VAST Data', OTHER: '其他 S3 兼容存储' }
export const regions = {
  S3: ['us-east-1', 'us-west-2', 'ap-southeast-1', 'ap-northeast-1', 'eu-west-1', 'cn-north-1'],
  OSS: ['cn-hangzhou', 'cn-shanghai', 'cn-beijing', 'cn-shenzhen', 'ap-southeast-1'],
  OBS: ['cn-north-4', 'cn-east-3', 'cn-south-1'],
  COS: ['ap-guangzhou', 'ap-shanghai', 'ap-beijing'],
}

export function endpointFor(type, region, internal = false) {
  if (!region) return ''
  return {
    S3: 'https://s3.' + region + (region.startsWith('cn-') ? '.amazonaws.com.cn' : '.amazonaws.com'),
    OSS: 'oss-' + region + (internal ? '-internal' : '') + '.aliyuncs.com',
    OBS: 'obs.' + region + '.myhuaweicloud.com',
    COS: 'cos.' + region + '.myqcloud.com',
  }[type] || ''
}

export function inferMethod(c) {
  if (c.authMethod) return c.authMethod
  if (c.storageType === 'FILE') return 'NONE'
  if (c.roleArn && !c.stsUnavailable) return 'ASSUME_ROLE'
  if (c.accessKeyId) return 'ACCESS_KEY'
  if (c.clientId) return 'SERVICE_PRINCIPAL'
  if (c.serviceAccountJson) return 'SERVICE_ACCOUNT'
  return ''
}

export function availableMethods(capabilities, type, compatible) {
  return (capabilities?.methods || []).filter(m => m.storageType === type
    && (!compatible || m.authMethod === 'ACCESS_KEY'))
}

export function soleMethod(list) {
  const enabled = list.filter(m => m.enabled)
  return enabled.length === 1 ? enabled[0].authMethod : ''
}

export function locationParts(value, scheme) {
  const prefix = value.match(/^[a-z0-9]+:\/\//i)?.[0] || scheme
  const raw = value.startsWith(prefix) ? value.slice(prefix.length) : value
  const [bucket, ...rest] = raw.split('/')
  return { prefix, bucket, path: rest.join('/') }
}

// 实时来源预览只判断是否已有身份，无需向服务端重复发送输入中的密钥。
export function previewDraft(draft) {
  const safe = { ...draft }
  for (const key of ['accessKeyId', 'secretAccessKey', 'clientId', 'clientSecret', 'serviceAccountJson', 'externalId']) {
    if (safe[key]) safe[key] = '******'
  }
  return safe
}

export function obsAgencyIssue(config) {
  if (config.authMethod !== 'OBS_AGENCY') return ''
  if (!/^[a-f0-9]{32}$/.test(config.domainId || '')) return '请填写委托方的 32 位十六进制账号 ID'
  if (!/^[A-Za-z0-9_.-]{1,64}$/.test(config.agencyName || '')) return '请填写委托名称，限 1 至 64 位字母、数字、点、下划线或短横线'
  const paths = config.allowedLocations || []
  if (paths.length !== 1 || !/^obs:\/\/[a-z0-9][a-z0-9-]{1,61}[a-z0-9]\/[A-Za-z0-9_.=-]+(?:\/[A-Za-z0-9_.=-]+)*\/?$/.test(paths[0])
      || paths[0].includes('..') || (paths[0] + '/').includes('/./')) return '委托认证仅支持一个已授权的 OBS 桶下目录'
  return ''
}
