import { fileURLToPath, URL } from "node:url";
import { defineConfig, loadEnv } from "vite";
import vue from "@vitejs/plugin-vue";
import Icons from "unplugin-icons/vite";
import IconsResolver from "unplugin-icons/resolver";
import AutoImport from "unplugin-auto-import/vite";
import Components from "unplugin-vue-components/vite";
import { ElementPlusResolver } from "unplugin-vue-components/resolvers";

// https://vitejs.dev/config/
export default defineConfig(({ mode }) => {
  const device = mode === 'development' && loadEnv(mode, process.cwd()).VITE_API
  const deviceSocket = device ? new URL(device) : undefined
  if (deviceSocket) {
    const tls = deviceSocket.protocol === 'https:'
    deviceSocket.protocol = tls ? 'wss:' : 'ws:'
    deviceSocket.port = String(Number(deviceSocket.port || (tls ? 443 : 80)) + 1)
  }
  return {
    plugins: [
      vue(),
      AutoImport({
        imports: ["vue", "vue-router", "pinia"],
        include: [/\.[tj]sx?$/, /\.vue$/, /\.vue\?vue/],
        dirs: ["src/components", "src/store", "*.d.ts"],
        eslintrc: {
          //enabled: true,
        },
        resolvers: [
          ElementPlusResolver(),
          IconsResolver({
            prefix: "Icon",
          }),
        ],
        dts: "./src/auto-imports.d.ts",
      }),
      Components({
        resolvers: [
          ElementPlusResolver(),
          IconsResolver({
            enabledCollections: ["ep"],
          }),
        ],
        dts: "./src/components.d.ts",
      }),
      Icons({
        autoInstall: true,
      }),
    ],
    base: mode === "development" ? "/" : "./",
    server: {
      port: 8080,
      proxy: device && deviceSocket ? {
        '/__device__/': {
          target: device,
          // Preserve Host and Origin as seen by the browser for Ktor's origin check.
          changeOrigin: false,
          rewrite: path => path.replace(/^\/__device__/, ''),
        },
        '/__device_socket__/': {
          target: deviceSocket.origin,
          ws: true,
          rewrite: path => path.replace(/^\/__device_socket__/, ''),
        },
      } : undefined,
    },
    resolve: {
      alias: {
        "@": fileURLToPath(new URL("./src", import.meta.url)),
        "@api": fileURLToPath(new URL("./src/api", import.meta.url)),
        "@utils": fileURLToPath(new URL("./src/utils/", import.meta.url)),
      },
    },
    esbuild: {
      drop: mode === "development" ? undefined : ["console", "debugger"],
    },
    build: {
      ...(mode === "standalone" && {
        outDir: "../web-reader/web/public",
        emptyOutDir: true,
      }),
      rollupOptions: {
        output: {
          manualChunks: (id) => {
            if (id.includes("node_modules")) {
              return "vendor";
            }
          },
        },
      },
    },
    css: {
      preprocessorOptions: {
        scss: {
          api: 'modern-compiler', // or 'modern'
        },
      },
    },
  }
});
