# Android APK

Android 版独立运行，不需要电脑、Python 或局域网服务。它使用与桌面版相同的 HTML / JavaScript / CSS 液态玻璃界面；在线查询与路线由手机上的 Java 完成，而不是桌面里的 Python 服务。

当前 main 只保留高德在线地点与路线。Android 版同样不捆绑 OSM、DuckDB、嵌入模型或 Valhalla。行程提示词与 `geoask.py` 里的 `PLAN_PROMPT` 是同一份文本。

## 安装与使用

将 `geoask-0.2.2-android.apk` 传到手机并打开安装。支持 Android 8.0（API 26）及以上，目标版本是 Android 15（API 35）。手机需要可用且较新的 Android System WebView / Chrome。APK 不包含特定 CPU 的本地库，支持 ARM、ARM64 和 x86 系列设备。

1. 打开“接口设置”，填写自己的 DeepSeek 或兼容 HTTPS 接口密钥，以及高德 **Web 服务 Key**。使用 JSON 模式或 Structured Outputs。
2. 点击“当前位置”并允许定位，或输入 WGS84 经纬度；也可长按地图设置起点。
3. 输入最多 6 站的出行安排，在弹窗逐站确认地点。更换前面的地点后，会重新查询后续站点。
4. 选择步行、骑行或驾车，规划真实道路路线。支持查询最后一站附近的停车场、查看分段指引，以及通过系统文件选择器保存 CSV。

首次启动不会自动发送定位或查询请求；地图会加载高德底图。定位只在点击“当前位置”时请求，不进行后台定位。关闭应用后不会保留后台查询服务。

Android 版的语言模型地址必须是 HTTPS，且不能在地址里附带账号、查询参数或密钥。桌面版仍可按原有规则使用本地 HTTP 兼容接口。

## 手机界面

界面按系统栏、刘海或打孔、以及键盘留出空间，避免内容画进状态栏或被键盘挡住。Android 11 及以上由应用自己处理这块边距；更早版本仍由系统留出状态栏，并用窗口缩放避开键盘。

- 可点控件至少约 48dp。输入框、多行文本和选择框使用 16px，减少聚焦时页面被放大。
- 返回键或返回手势先关闭打开的对话框。没有对话框时把应用退到后台，不结束进程。设置里的「退出应用」仍会关闭应用。
- 手指长按地图设置起点，并有短震动和边框提示。双指缩放地图，双击仍然放大。轻微移动不会立刻拖动地图。鼠标右键行为与桌面版相同。WebView 自身的页面捏合缩放已关闭，避免和地图手势抢。
- 手机竖屏把查询放在上方，地图占剩余高度，页面本身不滚动。查询区过高时只在查询区内部滚动。
- 系统深色模式不会把液态玻璃界面反色。三星 One UI 的 WebView 强制变暗也会关掉。
- 横屏或较宽的手机使用上下排列，而不是桌面的左右分栏。
- 导出使用系统的“创建文档”选择器，不申请存储权限。只接受 `content://` 地址。取消选择会清掉“请选择保存位置”的提示。底图主机允许 `webrd01` 到 `webrd04`，某一个子域失败时会改试下一个。
- 定位同时请求大致位置和精确位置。Android 12 及以上优先使用系统融合定位；用户只授予大致位置时仍可返回近似坐标。权限对话框的等待时间不计入 40 秒定位超时。

这些适配是按 Android 15 边到边、手势返回、WebView 和三星 One UI 的已知差异做的。本仓库这次没有在 Galaxy S23 Ultra 或其它真机上运行，不能把上述行为写成已在该机型上验证。

## 数据与密钥

- 语言模型收到输入的出行文字；高德在线服务收到搜索词和查询/路线坐标。查询需要网络和有效配额。
- 密钥不写入 APK，也不返回到前端配置。勾选保存后，设置用 Android Keystore 的 AES-GCM 密钥加密，保存在应用私有目录，并禁用云备份和设备迁移。取消保存或点击“清除本地保存”会删除已保存设置。
- 路线按输入顺序生成；不验证营业、演出安排或实时车位。“安静”等描述词不会用于筛选。
- 图形能力不足时，界面回退为可用的玻璃面板样式。具体折射效果取决于手机 GPU 与 WebView 版本。

## 从源码构建

需要 JDK 17+、Android SDK Platform 35 和 Build-Tools 35.0.0。项目附带 Gradle Wrapper。

```powershell
$env:JAVA_HOME = '你的 JDK 目录'
python scripts/build_android.py --sdk '你的 Android SDK 目录' --with-tests
```

```bash
export JAVA_HOME='你的 JDK 目录'
python scripts/build_android.py --sdk '你的 Android SDK 目录' --with-tests
```

输出在 `dist/android/`，包括 APK、SHA256 校验文件和构建验证报告。`--with-tests` 运行 JVM 引擎测试、Android lint，并构建单独的设备测试 APK；不会把测试接口或测试密钥放进正式 APK。

已连接的设备或模拟器可以再跑安装检查：

```bash
adb install -r dist/android/geoask-0.2.2-android.apk
adb install -r android/app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb shell am instrument -w com.geoask.app.test/com.geoask.app.SmokeInstrumentation
```

`scripts/verify_android.py --serial <设备序列号>` 会安装这两个 APK、运行上述仪器测试，并在应用自行启动后截一张图。测试使用合成的接口数据，不调用付费模型或真实高德地点/路线接口。正式 APK 通过 HTTPS 直连用户配置的服务，拒绝携带密钥的重定向。

首次构建会在被 Git 忽略的 `.cache/android-signing/` 中创建签名密钥和密码文件。请妥善备份整个目录，后续覆盖安装必须使用同一签名。也可设置 `GEOASK_ANDROID_KEYSTORE`、`GEOASK_ANDROID_STORE_PASSWORD` 和 `GEOASK_ANDROID_KEY_PASSWORD`，使用已有的 `geoask` alias。不要把密钥库、`local.properties` 或 SDK 缓存提交到仓库。

应用代码与 Lens 组件遵循 MIT 许可；相应许可证均包含在 APK 资源中。

## 验证范围

2026-11-02 曾在 Android 15 / API 35 模拟器上跑过合并前那棵树的仪器测试：22 项检查通过，玻璃材质处于实际渲染状态，且只使用了合成接口。API 26–34 和实体手机当时没有测过。

这次移植之后又在 Android 15（API 35）模拟器上重跑了同一套仪器测试。模拟器配置是 Pixel 6 外形（1080×2400）、`google_atd` 系统映像，不是 Galaxy S23 Ultra，也不是实体手机。结果是 22 项检查通过，玻璃材质为实际渲染（`glass=active`），仍然只使用合成接口。同一次检查还包括 15 项 JVM 引擎测试、Android lint，以及签名正式 APK 和单独的设备测试 APK。

仪器测试没有打开系统定位授权框，也没有走到文件选择器。键盘、刘海机型、三星 One UI 和 API 26–34 都还没有在对应设备上复验。

手机可用性修改（双指缩放、返回退到后台、一屏布局、导出取消）重新打了签名包，并在同一类模拟器上再跑仪器测试。这次 `google_atd` 映像没有状态栏 inset，WebView 顶边在 y=0，所以「不要压住状态栏」这一项失败，后面的检查没有继续。这仍然不是实体手机的结果。
