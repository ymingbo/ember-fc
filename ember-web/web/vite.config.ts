import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { readFileSync, statSync } from 'node:fs';
import { resolve } from 'node:path';

/**
 * 读出 public/wasm 下 wasm 与 data 的真实字节数，构建时注入前端。
 *
 * 前端加载前拿这两个数做一致性校验：和服务器上实际的文件大小比对，
 * 不一致就强制穿透缓存重取，仍不一致就明确报错。
 * 这样「.js 是新的、.data 是旧的」这种错配不会再变成
 * 「缺少 mapper 号 167 的插件」之类的怪现象。
 */
function wasmAssetSizes() {
  const dir = resolve(__dirname, 'public/wasm');
  const sizeOf = (name: string) => {
    try {
      return statSync(resolve(dir, name)).size;
    } catch {
      return 0;
    }
  };
  const hashOf = (name: string) => {
    try {
      const buf = readFileSync(resolve(dir, name));
      let hash = 0x811c9dc5;
      for (const byte of buf) hash = Math.imul(hash ^ byte, 0x01000193) >>> 0;
      return hash.toString(36);
    } catch {
      return '0';
    }
  };
  return {
    dataSize: sizeOf('ember_wasm.data'),
    wasmSize: sizeOf('ember_wasm.wasm'),
    dataHash: hashOf('ember_wasm.data'),
    wasmHash: hashOf('ember_wasm.wasm'),
  };
}

// https://vitejs.dev/config/
export default defineConfig({
  plugins: [react()],
  /*
   * 构建号：注入到前端里，给 wasm/data 的 URL 加 ?v= 用。
   *
   * .wasm 和 .data 的文件名是固定的，静态服务器普遍长缓存；一旦浏览器缓存了旧
   * .data 而 .js 是新的，胶水代码里内嵌的插件偏移表就和实际内容错位，
   * 表现为「缺少 mapper 号 167 的插件」这类假报错，或插件内容张冠李戴。
   */
  define: {
    ...(() => {
      const s = wasmAssetSizes();
      return {
        __EMBER_BUILD__: JSON.stringify(String(Date.now())),
        __EMBER_DATA_SIZE__: JSON.stringify(s.dataSize),
        __EMBER_WASM_SIZE__: JSON.stringify(s.wasmSize),
        __EMBER_DATA_HASH__: JSON.stringify(s.dataHash),
        __EMBER_WASM_HASH__: JSON.stringify(s.wasmHash),
        /* 🔴 2026-12-22 先生：「以后测试版都要把版本号打在关于里面，
         * 正式版同样，打正式版版本号」。
         * 由打包脚本注入：`--release` 时 `__EMBER_RELEASE__='1'`，
         * 关于框显示纯发布号（如 v1.5.1）；否则显示
         * `v1.5.1-test-w3.17.41`（与打包文件名同规范）。
         * 环境变量 EMBER_RELEASE=1 由 package-dist.py 设置。 */
        __EMBER_RELEASE__: JSON.stringify(process.env.EMBER_RELEASE === '1' ? '1' : '0'),
      };
    })(),
  },
  /* 相对 base：包解压到任意子目录（http://host/xxx/）都能跑。
     默认的 '/' 会让 index.html 去 http://host/assets/... 找脚本，
     放子目录时全部 404，页面只剩一个空 #root —— 就是「一片白板」。 */
  base: './',
  server: {
    port: 5173,
    headers: {
      'Cross-Origin-Opener-Policy': 'same-origin',
      'Cross-Origin-Embedder-Policy': 'require-corp',
    },
  },
  build: {
    outDir: 'dist',
    /* 🔴 2026-12-24 第三方审查 P2-1：默认不再生成 sourcemap。
       dist 一发布，别人用开发者工具就能还原完整 TS 源码与注释
       （注释里有内部路径、实测数据、设备型号等），发布包也显著变大。
       需要排查时用 EMBER_SOURCEMAP=1 临时打开。
       若要保留线上排查能力，可改 'hidden' 并且只把 map 上传监控、不随包发布。 */
    sourcemap: process.env.EMBER_SOURCEMAP === '1',
    rollupOptions: {
      output: {
        manualChunks: {
          'ember-wasm': ['./src/ember/ember_wasm.js'],
        },
      },
    },
  },
  optimizeDeps: {
    exclude: ['ember-wasm'],
  },
  assetsInclude: ['**/*.wasm', '**/*.data'],
});
