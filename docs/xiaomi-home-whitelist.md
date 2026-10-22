# 小米电视 HOME 白名单排查与迁移记录

记录日期：2026-10-22。适用设备是本次连接的 Xiaomi MiTV-ASTR0 / `blueplanet`，
Android 11，HyperOS `OS2.0.5.0.RSTAATV`。其他型号、地区版本和后续固件需重新检查，
不能直接沿用包名、IP 或系统组件处理方式。

## 结论与当前状态

本次 HOME 黑屏的关键原因是固件对第三方 HOME 包名的限制。原包 `com.gathin.tvhome`
能安装、能直接打开，但系统仍会解析到小米 Settings 中的 `FallbackHome`。
采用本机允许且未被占用的 `com.ts.launcher` 后，在 Settings 保持启用的条件下，
系统能够解析并启动 CleanYourTV 作为 HOME。

- 当前安装包名：`com.ts.launcher`；Java namespace 仍是 `com.gathin.tvhome`。
- HOME 组件：`com.ts.launcher/com.gathin.tvhome.MainActivity`。
- 小米原桌面 `com.mitv.tvhome` 保持禁用，Settings 保持启用。
- 旧版 `com.gathin.tvhome` 已停用但保留数据，未卸载。
- 原有私有设置、应用排序和外部壁纸已迁移；驻留服务继续保留。

## 如何确认根因

### 先区分进程、入口和系统 HOME

以下结果不能互相替代：

1. `pm path` 有结果，仅说明应用已安装。
2. 显式启动组件成功，说明桌面自身可以运行。
3. `set-home-activity` 打印 `Success`，仅说明命令返回成功；本次曾出现成功后仍选中 FallbackHome。
4. HOME 查询及隐式 HOME 启动均指向新组件，才证明系统实际选择了新桌面。
5. 实体遥控器、重启后的状态，仍要分别验证。

```sh
adb devices -l
adb -s <当前电视序列号> shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb -s <当前电视序列号> shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb -s <当前电视序列号> shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
```

本次活跃 HOME 候选中，Settings 的 `.entry.FallbackHome` 优先级是 `-1000`，
CleanYourTV 是 `0`。因此不能把这次问题解释为 Settings 优先级更高。
Settings 包还声明了升级用的 HOME Activity，但声明存在不等于它当前已启用并参与解析。

### 从本机日志及框架核对白名单

用户提供的方向是从 `MitvConfigParser` 日志查允许的包名。本次也在电视自身
`services.jar` 中确认了对应逻辑：

- `com.android.server.pm.MitvSettings.isThirdpartyHomeAllowed()` 查询白名单标志 `0x4`。
- `MitvSettingsCommon.APP_WHITELIST_ALLOW_THIRDPARTY_HOME` 的值为 `0x4`。
- 本机启动日志存在 `[White] com.ts.launcher=511`，且 `511 & 0x4 != 0`。
- 安装前确认本机没有占用 `com.ts.launcher` 的应用。

```sh
adb -s <当前电视序列号> logcat -d -s MitvConfigParser | grep -F '[White]'
adb -s <当前电视序列号> shell pm path com.ts.launcher
```

`grep -F` 是按字面匹配；普通正则中的 `[White]` 是字符集合，不能用它准确匹配标签。
日志可能已经轮换：查不到记录不代表没有白名单，也不要因此盲目换包名。
日志中的数值是标志位，不能把每一条 `[White]` 都直接视为允许 HOME。

本次用本机 Android SDK 的 APK Analyzer 检查了框架和 LM APK；REA 的 Android
分析工具因缺少 JADX MCP JAR 不可用。结论来自实际字节码及设备运行结果，未安装额外分析引擎。

## LM Ultimate 和 Settings 的连带影响

用户提供的 APK 是 `com.wolf.lmu`，版本 `1.0.1`。其禁用逻辑会解析当前 HOME 包，
如果是系统应用，则执行包级 `pm disable-user --user 0 <包名>`。
它不能仅凭 HOME 身份区分“电视桌面”与“兼任 HOME 的系统设置”。

Settings 的 FallbackHome 被选中时，LM 会连同整个 `com.xiaomi.mitv.settings` 一起禁用，
从而使 Wi-Fi、信源设置失效。恢复 Settings 后，这些功能恢复，用户也确认语音关机恢复。
不能为了屏蔽 FallbackHome 而禁用整个 Settings 包。

本次尝试对 `.entry.FallbackHome` 单独执行 `pm disable` 和 `pm disable-user`，
均被系统以 `SecurityException` 拒绝；不能把它记录为可用方案。
本机应使用兼容包名与实际 HOME 绑定，不再依赖 LM 的系统桌面禁用按钮。

LM 自身还出现过启动闪退：`MainActivity.B()` 在 HOME 查询返回空值时直接读取
`ResolveInfo.activityInfo`。原 APK 没有声明 HOME 包查询能力。
当时通过将 CleanYourTV 安装为 `--force-queryable` 恢复其可查询性，实测 LM 能再次打开。
这是 LM 的兼容问题，与固件是否允许某包担任 HOME 是两个独立问题。

## 包名构建和数据迁移

Gradle 通过 `launcherApplicationId` 支持兼容包名，默认构建仍使用原包名：

```sh
cd launcher
./gradlew assembleRelease lintRelease -PlauncherApplicationId=com.ts.launcher
```

保留 Java namespace 可以避免为了改变安装身份而搬动源码、资源引用及模块协议。
相应地，ADB 组件路径必须写成 `新包名/原类全名`，不能写 `com.ts.launcher/.MainActivity`。

部署和后续主题、视频壁纸、Unsplash 配置使用 `TV_PACKAGE=com.ts.launcher`。
已调整的 macOS/Linux 脚本是 `launcher/build-and-install.sh`、`tools/theme.sh`、
`tools/wallpaper_video.py`、`tools/unsplash_setup.py`；不能假定其他脚本已自动适配。

迁移时需要分别处理：

1. 私有 `shared_prefs/` 和 `files/`：包含桌面设置、滚动位置、应用顺序等。
2. 外部 `/sdcard/Android/data/<包名>/files/`：包含主题配置、图片、视频、元数据和私有密钥文件。
3. 已保存的绝对壁纸路径：必须把旧包目录改为新包目录，不能只复制媒体。
4. 定位权限、节电白名单及启用的无障碍服务：按新包身份设置，同时保留原有小爱服务。

本次使用同一签名的临时调试构建配合 `run-as` 导出和导入私有数据，随后恢复正式构建；
最终部署的是 release APK。旧包及其数据在新包验证完成前一直保留。
备份包含密钥和私有偏好，不应提交到 Git，也不要在日志中打印密钥内容。

这台 MIUI 电视上，普通 `adb push` 可能因所有权更新失败；使用 shell 数据流传输。
tar 解包外部目录时曾因设置目录时间失败，使用 `tar -m` 后完成迁移，不需要更改系统目录权限。

## 临时补救措施的边界

**普通应用任务入口仅用于 HOME 无法返回自身时的备用恢复。** 本次曾靠任务管理器找回桌面，
因此保留了复用桌面界面的 `AppEntryActivity`。HOME 修复后，不必特别维持这个入口；
按用户要求，当前实现先保留不动。

这不是通用规则，不是后续架构或功能设计的依据，也不要求其他设备复制此做法。
未来若单独清理该临时入口，应同时检查 Manifest、安装/主题重启脚本和驻留通知的目标，
但不能据此顺带改动现有桌面行为。

前台驻留服务与节电白名单提高进程保留机会，但不能修复 HOME 包名过滤，也不保证进程
永远不被终止。`android:persistent` 不是普通侧载应用可据此获得的系统驻留权限。
本次没有修改其他应用的清理策略或全局进程限制。

## 已验证和仍需验证的内容

已完成：release 构建和 Lint、部署脚本语法检查、设备端新包运行、HOME 查询和隐式启动、
Settings 保持启用时打开 Wi-Fi 并返回 HOME、打开原生信源选择面板、视频壁纸恢复、
前台服务运行，以及从任务管理器的 CleanYourTV 项返回普通应用入口。

本次验收没有实际切换 HDMI/AV 源，没有更换 Wi-Fi 网络，也没有重启电视验证持久性。
最终包的实体遥控器 HOME 键和重启后行为仍应手动验收；不要把注入标准 HOME 键的成功
表述成实体遥控器所有按键映射都已确认。

手动验收顺序：从另一应用按实体 HOME；打开设置和信源面板后再返回；如需备用恢复，
从任务管理器选中 CleanYourTV；最后在方便时重启，确认仍能进入桌面且设置功能可用。
