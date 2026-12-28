import { endpointFor } from './storageAuthMethods.js'

export function camRoleIssue(config) {
  if (config.authMethod !== 'CAM_ROLE') return ''
  if (!/^qcs::cam::uin\/[0-9]+:role(Name\/[A-Za-z0-9_+=,.@-]{1,128}|\/[0-9]+)$/.test(config.roleArn || '')) {
    return '请填写腾讯云 CAM 角色 ARN，包含账号 UIN 和角色名或角色 ID'
  }
  const paths = config.allowedLocations || []
  if (paths.length !== 1 || !/^cosn:\/\/[a-z0-9][a-z0-9-]*-[0-9]+\/[A-Za-z0-9_.=-]+(?:\/[A-Za-z0-9_.=-]+)*\/?$/.test(paths[0])
      || paths[0].includes('..') || (paths[0] + '/').includes('/./')) return '请填写一个已授权的 COS 目录，桶名需包含 APPID'
  if (!/^[a-z]+-[a-z0-9-]+$/.test(config.bucketRegion || '') || config.endpoint !== endpointFor('COS', config.bucketRegion)
      || config.useHttps === false) return 'CAM 角色需要对应区域的腾讯云 HTTPS 端点'
  return ''
}
