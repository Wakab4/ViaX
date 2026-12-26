<h1 align="center">ViaX</h1>

<p align="center"><strong>简体中文</strong> | <a href="README.en.md">English</a></p>

一个使用Kotlin编写的Webview轻量浏览器

## 功能增强

- 二维码扫描支持双指放大和缩小取景画面。
- 支持向网页中嵌套的 `iframe` 注入匹配的用户脚本。
- 增强 AdGuard 规则支持，兼容脚本命令（Scriptlets）和扩展 CSS，可拦截点击触发的广告跳转、隐藏广告并清理跟踪参数。
  - 在支持 Cookie 拦截的 WebView 上，可针对匹配的 GET 和 HEAD 请求过滤 Cookie、处理 HTTP 头、追加内容安全策略（CSP）和替换文本正文。
  - 仅受信任的规则可直接执行 JavaScript、删除 HTTP 头或替换正文。
- 移除资源嗅探和用户脚本注入的内置黑名单。
- 支持隐藏书签文件夹，可在书签页的「更多」中临时显示并恢复。
- 「设置 → 网站数据」可按 WebView 报告的存储大小排序，支持勾选删除指定网址的 Cookie，也可在列表中多选清理站点及其子域的 Cookie、缓存和网页存储。
- 在「设置 → 代理」为网页和内置下载配置 HTTP、HTTPS 或 SOCKS5 代理，用户名和密码可选。配置后可在浏览器菜单快速开关代理。

## 功能截图

<table>
  <tr>
    <td align="center">
      <a href="docs/images/settings-categories-zh.png"><img src="docs/images/settings-categories-zh.png" width="180" alt="设置分类"></a><br>
      <strong>设置分类</strong>
    </td>
    <td align="center">
      <a href="docs/images/settings-search-zh.png"><img src="docs/images/settings-search-zh.png" width="180" alt="设置搜索"></a><br>
      <strong>设置搜索</strong>
    </td>
    <td align="center">
      <a href="docs/images/proxy-settings-zh.png"><img src="docs/images/proxy-settings-zh.png" width="180" alt="代理设置"></a><br>
      <strong>代理设置</strong>
    </td>
    <td align="center">
      <a href="docs/images/customize-menu-zh.png"><img src="docs/images/customize-menu-zh.png" width="180" alt="定制菜单中的功能图标"></a><br>
      <strong>定制菜单</strong>
    </td>
  </tr>
</table>

## 构建

```powershell
.\gradlew.bat :app:assembleDebug
```

## 免责声明

本仓库代码均由大语言模型（LLM）生成。
