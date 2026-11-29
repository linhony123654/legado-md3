# 阅读 Web 独立版

浏览器通过 Go 服务搜索小说、查看书籍首页、读正文和追更。安卓在本机执行书源规则。两个客户端可共享书架和阅读进度。

## 本机启动

使用已打包的可执行文件时，在解压目录运行下列命令。第一行生成一个令牌，请保存它，后面网页登录和安卓连接都使用这一串。

```sh
openssl rand -hex 32
export LEGADO_READER_TOKEN='粘贴刚生成的令牌'
./legado-web-reader -data ./reader-data
```

从源码构建时，在仓库根目录运行以下命令。构建使用本项目的 Node、pnpm 和 Go 1.26 或更新版本。生成的可执行文件内嵌网页。

```sh
pnpm --dir modules/web install --frozen-lockfile
pnpm --dir modules/web build:standalone
(cd modules/web-reader && CGO_ENABLED=0 go build -trimpath -o legado-web-reader .)
```

在浏览器打开 [本机书架](http://127.0.0.1:8788)，输入启动时设置的令牌。用「导入书源」选择安卓导出的 JSON，再搜索书名。下次启动继续使用同一令牌和数据目录。SQLite 数据库保存在该目录，可以在服务停止后备份。

## 安卓书架同步

在服务前配置 HTTPS 反向代理，并传递原始 Host 与 `X-Forwarded-Proto: https`。也可以给 Go 服务传入 `-listen`、`-tls-cert` 和 `-tls-key`，使用手机信任的服务器证书。

在安卓打开「我的 → 设置 → 备份与恢复 → 网页版书架同步」，填写 HTTPS 根地址和令牌。首次连接合并两边的普通网文和分组。书架上架、移出与分组改动在应用打开并联网时同步。网页新添的书使用同一书源时，可以在安卓导入相同的书源 JSON。

## 缤纷云 S3

参考 [配置示例](./reader.example.json)，用 `-config /path/to/reader.json` 指定。凭据从 `AWS_ACCESS_KEY_ID`、`AWS_SECRET_ACCESS_KEY` 和可选的 `AWS_SESSION_TOKEN` 读取。

- `progress` 填安卓默认容器的端点、桶、前缀和区域。安卓开启「同步阅读进度」后，Go 版和安卓会使用同一份阅读记录。目录一致时按章节和 UTF-16 正文位置续读。两端使用相同正文和段落设置时，章内位置能对齐。
  - **Same-device sequential progress coalescing**: Continuous forward reading from the same Web/Android device overwrites the active resume point in place (keeping a single continue-reading entry), retaining historical snapshots only on cross-device switches, large chapter jumps, or manual rollback overrides.
- `cache` 填安卓用于章节缓存的容器。网页搜索会列出匹配的云端缓存书籍，也可以打开书架中匹配的缓存正文。支持带章节清单的缓存包。

_Updated: 2026-11-29 19:33 +08:00 · Gemini 4 Neon_

## 书源范围

首版支持常规 HTML/CSS、XPath、JSONPath、正则替换、GET/POST、分页目录和正文，以及基本的 JavaScript 和部分 `java.*` 接口。调用安卓 WebView 或外部 Java 类的源需要单独适配。

只有在自管的内网测试书源场景才在 JSON 配置里加入 `sourceOrigin`，值为明确的 `host:port`。公开书源使用默认设置。

## 验证命令

```sh
(cd modules/web-reader && go test ./... && go vet ./...)
pnpm --dir modules/web build
pnpm --dir modules/web build:standalone
```
