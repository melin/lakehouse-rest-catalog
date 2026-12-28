import { test } from 'node:test'
import assert from 'node:assert/strict'
import { storageAuthHints } from '../../src/utils/storageAuthHints.js'

test('源身份只负责扮演，目标角色负责对象权限，直接访问不提示扮演', () => {
  for (const [type, user] of [['S3', 'IAM'], ['OSS', 'RAM']]) {
    const role = storageAuthHints(type, 'ASSUME_ROLE', 'ACCESS_KEY')
    assert.ok(role.accessKeyId.includes(user))
    assert.match(role.source, /sts:AssumeRole.*信任/)
    assert.match(role.roleArn, /指定目录/)
    assert.match(storageAuthHints(type, 'ASSUME_ROLE', 'WORKLOAD_IDENTITY').source, /无需填写密钥/)
    assert.doesNotMatch(storageAuthHints(type, 'ACCESS_KEY').method, /AssumeRole/)
  }
})

test('平台委托和服务身份分别说明权限，避免提示用户另填访问密钥', () => {
  for (const [type, method, permission] of [
    ['OBS', 'OBS_AGENCY', '委托'], ['COS', 'CAM_ROLE', 'CAM'],
    ['AZURE', 'MANAGED_IDENTITY', 'generateUserDelegationKey'], ['AZURE', 'SERVICE_PRINCIPAL', 'generateUserDelegationKey'],
    ['GCS', 'WORKLOAD_IDENTITY', 'storage.objects.get'], ['GCS', 'SERVICE_ACCOUNT', 'storage.objects.get'],
  ]) {
    const tips = storageAuthHints(type, method)
    assert.ok(tips.method.includes(permission))
    assert.equal(tips.accessKeyId, undefined)
  }
})
