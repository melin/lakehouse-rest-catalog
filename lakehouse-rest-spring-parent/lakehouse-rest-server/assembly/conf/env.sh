# SPDX-License-Identifier: Apache-2.0
# 可通过部署环境覆盖。JVM 参数使用 JAVA_TOOL_OPTIONS。
# 默认使用生产配置，数据库和认证变量见仓库 README 的生产部署章节。
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-prod}"
