// SPDX-License-Identifier: Apache-2.0
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  root: 'realm',
  base: '/console/realm/',
  plugins: [vue()],
  build: {
    outDir: '../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/static/console/realm',
    emptyOutDir: true,
  },
})
