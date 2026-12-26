<h1 align="center">ViaX</h1>

<p align="center"><a href="README.md">简体中文</a> | <strong>English</strong></p>

A lightweight Android WebView browser written in Kotlin.

## Features

- Pinch to zoom in or out while scanning a QR code.
- Inject matching userscripts into nested `iframe` elements.
- Expanded AdGuard rule support includes scriptlets and extended CSS to block click-triggered ad redirects, hide ads, and strip tracking parameters.
  - On WebViews with cookie interception, rules can filter cookies, inspect HTTP headers, add Content Security Policy (CSP) directives, and rewrite text responses for matching GET and HEAD requests.
  - Only trusted rules can run JavaScript directly, remove HTTP headers, or rewrite response bodies.
- ViaX removes the built-in blocklists for resource detection and userscript injection.
- Hide bookmark folders. Use the More menu on the Bookmarks page to show hidden folders temporarily or make them visible again.
- In Settings → Website data, sort sites by the storage size reported by WebView. Delete cookies for a specific URL or select multiple sites to clear cookies, cache, and web storage for those sites and their subdomains.
- In Settings → Proxy, configure an HTTP, HTTPS, or SOCKS5 proxy for web pages and built-in downloads. The username and password are optional. Once configured, you can toggle the proxy from the browser menu.

## Screenshots

<table>
  <tr>
    <td align="center">
      <a href="docs/images/settings-categories-en.png"><img src="docs/images/settings-categories-en.png" width="180" alt="Settings categories"></a><br>
      <strong>Settings categories</strong>
    </td>
    <td align="center">
      <a href="docs/images/settings-search-en.png"><img src="docs/images/settings-search-en.png" width="180" alt="Settings search"></a><br>
      <strong>Settings search</strong>
    </td>
    <td align="center">
      <a href="docs/images/proxy-settings-en.png"><img src="docs/images/proxy-settings-en.png" width="180" alt="Proxy settings"></a><br>
      <strong>Proxy settings</strong>
    </td>
    <td align="center">
      <a href="docs/images/customize-menu-en.png"><img src="docs/images/customize-menu-en.png" width="180" alt="Action icons on the Customize menu screen"></a><br>
      <strong>Customize menu</strong>
    </td>
  </tr>
</table>

## Build

```powershell
.\gradlew.bat :app:assembleDebug
```

## Disclaimer

Large language models (LLMs) generated all code in this repository.
