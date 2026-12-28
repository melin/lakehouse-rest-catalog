// 只用于字段说明。切换身份时按当前方式重新生成，不读取表单中的密钥或令牌。
const readWrite = '只读时允许列举指定目录和读取对象。写入时按需增加上传、分片和删除权限。'
const azure = '需在存储账户或上级范围取得 generateUserDelegationKey 权限，并按需授予目标目录的列举、读取或写入权限。引擎只获得目录 SAS。'
const gcs = '仅授予目标桶所需的 storage.objects.list 和 storage.objects.get，写入时按需增加 create 和 delete。引擎只获得限权令牌。'

export function storageAuthHints(type, method, source) {
  if (method === 'ASSUME_ROLE') {
    const ram = type === 'OSS'
    const user = ram ? '阿里云 RAM 用户' : 'AWS IAM 用户'
    const permission = '源身份只需获准对目标角色执行 sts:AssumeRole，目标角色的信任策略需允许该身份。'
      + (ram ? '' : '使用会话标签时还需允许 sts:TagSession。')
    const key = '与访问密钥认证使用同一种密钥。可从' + user + '的安全凭证中创建。仅用于申请临时凭据，不会下发给引擎。'
    return {
      method: '平台用源身份扮演目标角色，引擎使用角色的临时凭据访问' + (ram ? ' OSS。' : ' S3。'),
      source: (source === 'WORKLOAD_IDENTITY' ? '使用平台已配置的工作负载身份，无需填写密钥。'
        : source === 'ACCESS_KEY' ? '使用' + user + '的访问密钥。' : '选择平台调用 STS 时使用的身份。') + permission,
      accessKeyId: key + permission,
      secretAccessKey: '填写与上方 ID 配对的密钥。' + key,
      roleArn: '填写' + (ram ? ' RAM' : ' IAM') + ' 控制台中目标角色的 ARN。角色只需访问已授权的桶和目录。' + readWrite,
      externalId: '目标角色的信任策略要求 ExternalId 时，填写与策略一致的值。其他情况留空。',
    }
  }
  if (method === 'ACCESS_KEY') {
    return {
      method: '引擎直接使用保存在 Catalog 中的长期访问密钥。' + readWrite
        + (type === 'COS' ? 'Paimon 使用 COSN。Iceberg 使用 HadoopFileIO 时需单独配置 COSN 凭据。Lance 请使用 S3 兼容端点。' : ''),
      accessKeyId: '填写有权访问指定桶和目录的用户密钥 ID。' + readWrite,
      secretAccessKey: '填写与上方 ID 配对的密钥。保存后不回显。',
    }
  }
  if (method === 'CAM_ROLE') return {
    method: '平台使用已配置的身份调用腾讯云 STS，无需填写 SecretId 和 SecretKey。源身份需获准扮演指定 CAM 角色，角色需信任该身份。',
    roleArn: '填写已授权的 CAM 角色 ARN。桶名需带 APPID，并指定一个目录。' + readWrite + '长作业需安装 COSN 连接器和续期插件。',
  }
  if (method === 'OBS_AGENCY') return {
    method: '平台 IAM 用户只需获得切换指定委托的权限，无需在此填写密钥。引擎获得临时凭据。',
    domainId: '填写创建委托的华为云账号 ID，不填 IAM 用户 ID 或项目 ID。',
    agencyName: '填写委托方创建的委托名称。委托仅需目标桶的元数据和指定目录的访问权限。' + readWrite + '长作业需安装 OBS 连接器和续期插件。',
  }
  if (method === 'SERVICE_PRINCIPAL') return {
    method: '平台用服务主体申请用户委派密钥。' + azure,
    tenantId: '填写应用注册所在的 Microsoft Entra 租户 ID。',
    clientId: '填写应用注册中的应用程序（客户端）ID。',
    clientSecret: '填写客户端密钥的值，不填密钥 ID。密钥不会下发给引擎。',
  }
  if (method === 'MANAGED_IDENTITY') return { method: '使用服务端虚拟机的系统分配托管身份，指定一个 abfss:// 目录。' + azure }
  if (method === 'SERVICE_ACCOUNT') return { method: '使用 Google Cloud 服务账号。' + gcs,
    serviceAccountJson: '粘贴服务账号密钥文件的完整 JSON。私钥不会下发给引擎。' }
  if (method === 'WORKLOAD_IDENTITY') return { method: '通过 GKE 元数据服务获取身份，指定已授权的 gs:// 目录。' + gcs }
  return { method: '选择访问存储所使用的身份。可用方式由平台配置决定。' }
}
