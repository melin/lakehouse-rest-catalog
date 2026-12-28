import { test } from 'node:test'
import assert from 'node:assert/strict'
import { availableMethods, soleMethod, endpointFor, inferMethod, locationParts } from '../../src/utils/storageAuthMethods.js'

test('多选时等待用户选择，兼容存储只支持访问密钥', () => {
  const methods = ['ACCESS_KEY', 'ASSUME_ROLE'].map(authMethod => ({ storageType: 'S3', authMethod, enabled: true }))
  assert.equal(soleMethod(availableMethods({ methods }, 'S3', false)), '')
  assert.equal(soleMethod(availableMethods({ methods }, 'S3', true)), 'ACCESS_KEY')
  methods[0].enabled = false
  assert.equal(soleMethod(availableMethods({ methods }, 'S3', false)), 'ASSUME_ROLE')
  assert.equal(soleMethod(availableMethods({ methods }, 'S3', true)), '')
})

test('存量配置尊重禁用 STS 标志，隐式身份不伪装为访问密钥', () => {
  assert.equal(inferMethod({ roleArn: 'role', stsUnavailable: true, accessKeyId: '******' }), 'ACCESS_KEY')
  assert.equal(inferMethod({ roleArn: 'role', stsUnavailable: true }), '')
  assert.equal(inferMethod({ roleArn: 'role' }), 'ASSUME_ROLE')
  assert.equal(inferMethod({ storageType: 'S3' }), '')
})

test('区域端点与目录解析', () => {
  assert.equal(endpointFor('S3', 'cn-north-1'), 'https://s3.cn-north-1.amazonaws.com.cn')
  assert.equal(endpointFor('OSS', 'cn-hangzhou', true), 'oss-cn-hangzhou-internal.aliyuncs.com')
  assert.deepEqual(locationParts('s3a://bucket/db/table/', 's3://'), { prefix:'s3a://', bucket:'bucket', path:'db/table/' })
})

test('来源预览仅传存在标记，原始保存体保持不变', async () => {
  const { previewDraft } = await import('../../src/utils/storageAuthMethods.js')
  const value = { roleArn: 'role', secretAccessKey: 'example', serviceAccountJson: 'example', clientSecret: 'example' }
  assert.deepEqual(previewDraft(value), { roleArn: 'role', secretAccessKey: '******', serviceAccountJson: '******', clientSecret: '******' })
  assert.equal(value.secretAccessKey, 'example')
})

test('Azure 和 GCS 的免密方式按部署授权启用，编辑时保留已选方式', () => {
  for (const [storageType, authMethod, key] of [['AZURE', 'MANAGED_IDENTITY', 'SERVICE_PRINCIPAL'],
    ['GCS', 'WORKLOAD_IDENTITY', 'SERVICE_ACCOUNT']]) {
    const platform = { storageType, authMethod, enabled: true }
    const methods = [platform, { storageType, authMethod: key, enabled: false }]
    assert.equal(soleMethod(availableMethods({ methods }, storageType, false)), authMethod)
    assert.equal(inferMethod(platform), authMethod)
    methods[1].enabled = true
    assert.equal(soleMethod(methods), '')
    platform.enabled = false
    assert.equal(soleMethod(methods), key)
  }
})

test('OBS 委托与访问密钥互斥，委托需要账号、名称和单一授权目录', async () => {
  const { obsAgencyIssue } = await import('../../src/utils/storageAuthMethods.js')
  const value = { storageType: 'OBS', authMethod: 'OBS_AGENCY', domainId: 'a'.repeat(32),
    agencyName: 'lakehouse-reader', allowedLocations: ['obs://warehouse/team/'] }
  assert.equal(inferMethod(value), 'OBS_AGENCY')
  assert.equal(obsAgencyIssue(value), '')
  for (const change of [{domainId: 'bad'}, {agencyName: ''}, {allowedLocations: ['obs://warehouse/']},
    {allowedLocations: ['obs://warehouse/team/../other']}, {allowedLocations: [...value.allowedLocations, 'obs://another/a']}]) {
    assert.ok(obsAgencyIssue({ ...value, ...change }))
  }
  assert.equal(obsAgencyIssue({authMethod: 'ACCESS_KEY'}), '')
})

test('COS CAM 只接受已授权目录、角色标识和对应区域的官方端点', async () => {
  const { camRoleIssue } = await import('../../src/utils/storageAuthValidation.js')
  const value = { storageType: 'COS', authMethod: 'CAM_ROLE', roleArn: 'qcs::cam::uin/12345678:roleName/reader',
    bucketRegion: 'ap-guangzhou', endpoint: 'cos.ap-guangzhou.myqcloud.com', allowedLocations: ['cosn://warehouse-1250000000/team/'] }
  assert.equal(inferMethod(value), 'CAM_ROLE')
  assert.equal(camRoleIssue(value), '')
  for (const change of [{roleArn: ''}, {roleArn: 'arn:aws'}, {allowedLocations: ['cosn://warehouse/team']},
    {allowedLocations: ['cosn://warehouse-1250000000/']}, {allowedLocations: ['cosn://warehouse-1250000000/team/../other']},
    {endpoint: 'custom'}, {useHttps: false}, {bucketRegion: 'ap-shanghai'}]) {
    assert.ok(camRoleIssue({ ...value, ...change }))
  }
  assert.equal(camRoleIssue({authMethod: 'ACCESS_KEY'}), '')
})
