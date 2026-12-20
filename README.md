# JdcrFile

本地文件、打包资源与 Android 文档访问。共享模块 [file-core](file-core/src)，Android 示例 [app](app/src/main)。

[文档导航](docs/文档导航.md) · [使用指南](docs/使用指南.md) · [架构设计与演进](docs/架构设计与演进.md) · [离线开发百科](docs/开发百科.html)

下载后用浏览器打开 `docs/开发百科.html`，可离线搜索正文和代码、放大流程图。

## 本地集成版

[使用指南](docs/使用指南.md) 给出 `2026.12.20.1` 的最小依赖。应用只需要已发布的项目 Maven 目录。 从源码运行本仓库示例时，默认查找同级 `JdcrDependencies/sdk-repo`，也可用 `-PjdcrRepo=/绝对路径/sdk-repo` 指定。
