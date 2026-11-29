# remote-webview —— 网页渲染服务
#
# 供阅读器处理需要真实浏览器执行 JavaScript 才能取到正文的书源。
# 用 Playwright + WebKit 渲染，接口见 src/index.js 头部与 docs/ANALYSIS.md。
#
# 构建：
#   docker build -t remote-webview:latest .
#
# 运行：
#   docker run -d --name readerwebview --network reader-net \
#     --restart always -e TZ=Asia/Shanghai remote-webview:latest

FROM node:20-bookworm-slim

ENV TZ=Asia/Shanghai \
    PLAYWRIGHT_SKIP_BROWSER_GC=1 \
    NODE_ENV=production

WORKDIR /app

# 先装依赖，利用层缓存
COPY src/package.json src/package-lock.json* ./
RUN npm install --omit=dev --no-audit --no-fund \
 && npx playwright install --with-deps webkit \
 && npm cache clean --force

# 再拷源码（src 下所有 .js，避免新增模块时漏拷）
COPY src/*.js ./

EXPOSE 8050

# WebKit 在容器里需要 --no-sandbox 之类的能力，这里交给 Playwright 默认处理
CMD ["node", "index.js"]
