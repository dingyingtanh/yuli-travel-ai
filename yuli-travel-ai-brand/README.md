# 郁离·智旅 | Yuli Travel AI

本目录保存郁离·智旅的品牌标识，供网站、导航栏和浏览器标签页使用。

<img src="logo-original.png" alt="郁离·智旅原始品牌标识" width="240">

宣传语：智启旅程，探索无限。

## 项目命名
- GitHub / 根工程：`yuli-travel-ai`
- 前端：`yuli-travel-web`
- 后端：`yuli-travel-server`
- AI 模块预留名称：`yuli-travel-agent`

## 图标资源

| 资源 | 用途 |
| --- | --- |
| [logo-original.png](logo-original.png) | 1254 × 1254 原图，适合宣传图和较大的品牌展示 |
| [icon-128.png](icon-128.png)、[icon-192.png](icon-192.png)、[icon-512.png](icon-512.png) | 网页、应用图标和导航栏 |
| [favicon.ico](favicon.ico) | 浏览器标签页 |

## 前端使用示例

`yuli-travel-web/public/brand/` 已包含 `favicon.ico` 和 `icon-192.png`。如需显示下面示例中的页面标识，先将本目录的 `icon-128.png` 复制到该目录。可以在 Vite 的 `index.html` 中用 `%BASE_URL%` 引用这些资源。

```html
<title>郁离·智旅 | Yuli Travel AI</title>
<link rel="icon" href="%BASE_URL%brand/favicon.ico" sizes="any">
<link rel="apple-touch-icon" href="%BASE_URL%brand/icon-192.png">
<img src="%BASE_URL%brand/icon-128.png" alt="郁离·智旅" width="48" height="48">
```

## 品牌配色（建议值）
- 青色：#20C9DB
- 蓝色：#2861E6
- 紫色：#8553EF
- 金色：#FFDB76

小尺寸图标由原图缩放，并非独立简化设计；上线前建议检查标签页中的识别度。
