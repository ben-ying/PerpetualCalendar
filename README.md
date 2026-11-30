# 万年历 · Android

独立 Android 应用，Kotlin + Jetpack Compose，最低 Android 8.0（API 26），支持 1901—2099 年。公历、农历、节气与节日离线计算，跟随系统深浅色。

## 使用

- 月历周一开始，左右拖动时相邻月份跟随手指滑动，松手吸附或回弹；箭头切月也有分页动画。点击年月跳转，点击日期查看详情。
- 首页“回到今天”恢复当天。小年采用腊月二十三，闰月不重复显示传统节日。
- 长按桌面空白处，在小组件列表选择“万年历”：今日卡片默认 2×2，整月日历默认 4×4，可调整大小。
- 添加任一种小组件时，可设置背景透明度 0—100%，预览后保存；文字不随背景变淡。每个实例独立保存，取消不修改设置。支持重新配置的桌面可长按组件进入设置，其他桌面可重新添加。
- 两类组件均为黑色背景，普通文字为白色，保留节日绿色和周末红色；“休”圆标底色与 App 一致，使用 `#07C160`。
- 整月组件不显示底部休班说明行；未获取假期安排时仍提示休班状态未知。
- App 和整月组件使用同一款红色手绘圈标出当天，线条略有起伏并保留收笔缺口。组件每天当地午夜安排一次后台刷新，不需要打开 App；日期、时间、时区改变及重启后重新安排。跟随当前月份的组件跨月自动换月，手动浏览的月份保持不变。圈注只在当前显示的日期网格包含当天时出现。
- 月历组件独立保存浏览月份；点击“今天”恢复跟随当前月份，点击日期进入应用对应日期。
- 整月组件日期数字为 16sp，有无角标都保持居中；“休／班”独立叠放在数字右上方，文字为 9sp、圆标为 14dp。今日卡片分别显示节日与休班状态。App 和组件的节日与节气文字使用微信绿 `#07C160`，不加粗。App 的休班角标向右贴近日期格边缘，保留 9sp 文字与 14dp 圆标。
- “休／班”仅标注法定放假和调休日期，使用绿色“休”、红色“班”的小圆标和白字；普通周末不加角标。App 和 Widget 的周六、周日公历数字均为红色，包括调休上班的周末。
- Widget 浏览的年份未获取假期安排时，底部明确显示“某年休/班未知 · 假期安排未获取”；农历节日可以离线计算，但不能据此推断国务院放假和调休日期。
- 农历文字采用更深的灰绿色，节日采用深绿色。整月组件为中文字体保留自然行高，最小高度为 300dp；已有组件若被压得过矮，请向下拉高以完整显示农历与节日。
- 切月复用最近 7 个月的数据和相邻页面预加载结果，减少重复农历计算；下载假期、返回应用或日期变化后刷新缓存。
- 支持光棍节、程序员节、护士节、教师节等现代节日，以及按星期计算的母亲节、父亲节。同日有多个节日时优先显示传统节日，详情保留全部节日与节气；节日名称不代表当天法定放假。
- “休”表示放假，“班”表示调休上班。无年度假期数据时明确显示“暂无缓存”，不把未知日期当作正常工作日。

## 假期同步规则

采用 [NateScarlet/holiday-cn](https://github.com/NateScarlet/holiday-cn) 的年度 JSON 数据，来源包含国务院公告链接。该项目是公告整理数据源，并非国务院提供的 API。

1. 首次使用补取当年；设备本地日期达到每年 **11 月 1 日**（含当天）后，增加下一年作为获取目标。
2. `JobScheduler` 注册持久化的每日联网任务。打开应用、组件刷新、日期或时区改变、重启和升级后也会触发检查。
3. **按年份先查缓存**。只有响应校验通过并原子保存后才视为获取成功；成功年份不再发起 HTTP 请求，包括应用重启和跨年以后。
4. 下载前持久化本次尝试日期。后台及组件触发同一年度每天最多尝试一次；11 月 1 日起，下一年尚未成功缓存时，每次启动或从后台返回 App 都会在工作线程重新尝试，不受当天失败记录限制。断网、404、无效响应、存储失败等不标记成功；成功缓存后所有触发均跳过下载。当年数据仍按每日重试规则处理。
5. 校验年份、非空日期列表、日期唯一性、真实布尔值的休／班标记及国务院公告域名；拒绝超过 512 KB 的响应。缓存损坏后允许重新获取。
6. 多个后台触发共用同步锁。缓存存于应用私有目录 `files/holidays/`，不申请存储、通知或精确闹钟权限，不收集个人信息。

Android 可能因省电、应用待机、无网络或强行停止而延迟后台任务；不承诺 11 月 1 日零点运行。进入 App 的尝试使用应用进程内串行工作线程，不依赖后台任务合并；进程被系统终止时，下次进入仍可重试。已成功缓存的年份依照需求不自动刷新，因此数据源后续修订也不会重新下载；卸载或清除应用数据会清除缓存。组件使用系统允许的 30 分钟周期刷新，并响应时间变化和假期同步完成。

组件跨天刷新使用不需要精确闹钟权限的 `AlarmManager.setAndAllowWhileIdle`，显式广播到组件接收器，执行后安排下一次当地午夜；最后一个组件移除后取消任务。刷新无需网络，不依赖后台假期下载。Android 可能因省电策略延后执行，不能保证零点准时切换；强行停止应用后，需重新启动应用或让桌面重新激活组件。

## 构建与安装

需要 JDK 17 或 21、Android SDK Platform 35。将 SDK 路径写入未纳入版本控制的 `local.properties`，或设置 `ANDROID_HOME`。

```properties
sdk.dir=/your/path/to/Android/Sdk
```

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

产物为 `app/build/outputs/apk/debug/app-debug.apk`。使用 Gradle 8.9、AGP 8.7.3、Kotlin 2.0.21 和 Compose BOM 2024.12.01。依赖齐备后可加 `--offline` 离线构建。

### Release 签名构建

本机发布签名为 `.signing/release.p12`，配置为 `.signing/release.properties`，已排除出 Git；目录权限为 700，文件权限为 600。请安全备份整个 `.signing/`，后续更新必须使用同一密钥。

```bash
./gradlew :app:assembleRelease :app:lintRelease --offline --console=plain
```

已签名产物为 `app/build/outputs/apk/release/app-release.apk`。Gradle 从本机配置读取 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`；其他机器未提供配置时只会生成 unsigned APK。Release 使用独立的 RSA 3072 位密钥，不能直接覆盖此前使用 debug 签名安装的版本。卸载旧版会删除私有缓存和组件配置，请先保留所需数据。

## 验证

设备端测试使用 Android 自带 `Instrumentation`，不依赖第三方测试运行器：

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.ben.perpetualcalendar.test/com.ben.perpetualcalendar.CalendarInstrumentation
./gradlew :app:lintDebug
git diff --check
```

测试覆盖春节、除夕、闰月、闰日、节气、节日重叠、日期边界、年度获取时间门槛、成功去重、失败重试、并发触发、持久化、坏数据拒绝，以及真实 Widget 宿主渲染和多实例切月。测试创建独立临时宿主，结束时清理自己的组件并撤销临时绑定授权，不删除桌面的现有组件。真实 2026 数据快照仅用于测试，Git blob 为 `08ba80f53505dd89f789bda287c7c964b0387f35`。

也可以使用 `tools/test-device.sh --offline` 一次完成构建、安装和设备测试；脚本会检查测试汇总，断言失败时返回非零退出码。

## 依赖来源

农历算法使用 [6tail/lunar-java v1.7.8](https://github.com/6tail/lunar-java/tree/v1.7.8)，MIT 许可证。由于构建环境无法下载 Maven/Release 二进制，仓库内 `app/libs/lunar-1.7.8.jar` 由该版本 **31 个未修改的上游 Java 源文件**编译而来，逐个核对 Git blob 哈希；固定 Git tree：`9e1245dfb13bdca9b43100534e2796f36819ca46`。

- JAR SHA-256：`0d89d18ffb0aa5f488569c09e589ffee4319c208a8a0325c9e2bc51608610623`
- 重建：`python3 tools/rebuild-lunar.py`，需要 JDK 17+、Python 3、curl 和可访问 GitHub 的网络；编译器版本不同可能产生不同的 JAR 哈希。
- lunar 和 holiday-cn 的 MIT 许可随应用打包在 `assets/licenses/`。
