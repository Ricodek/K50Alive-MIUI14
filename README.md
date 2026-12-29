# 启航 · K50Alive v3.3（系统级单 Surface 一体化）

全新干净目录 `D:\K50Alive\v2`，保留旧工程 `D:\K50Alive\project` 不做任何改动（供参考与回滚备份）。复用原签名密钥 `D:\K50Alive\keys\local.p12`（SHA-256 `9c164873...9a4553`），可直接 `adb install -r` 覆盖安装。

## 架构设计
- **`src/Motion.java`**：严格对齐 OpenAlive `SceneMotion.java` 与 HyperAlive `Motion.java` 的 10 通道 cubic-bezier 曲线与时长（无弹簧过冲、无唤醒摇晃）：
  - `AOD → LOCK` (`tr0`)：`scale/y` `950ms` `EXPAND(0.13, 0.04, 0, 1)`，`distortion` `800ms` `DISTORT(0, 0.5, 0, 1)`，`blur` `183ms` `EASE`，`decorAlpha` `33ms`，`speed` `0ms` 立即停转，`photoAngle` `24ms` 最短角归位。
  - `LOCK / HOME → AOD` (`tr1/tr3`)：`scale/y` `650ms` `COLLAPSE(0.37, 0.04, 0.04, 1)`，`distortion` `650ms` `EASE`，`blur` `650ms` `BLUR_IN(0.17, 0, 0.83, 1)`，`speed` `650ms` 渐起至 `40°/s`。
  - `AOD → HOME` (`tr2`)：`scale/y` `1000ms` `CRASH_IN(0, 0, 0, 1)`，`distortion` `900ms` `DISTORT`，`blur` `183ms`。
  - `LOCK ↔ HOME` (`tr4/tr5`)：时钟/上浮 `220ms` 利落淡出。
  - 时钟 1:1 绑定：`clockT = sat((1.24 - scale) / (1.24 - 0.22))`。
  - 真实 AOD 模式下 `1.6s → 3.6s` 做 C¹ 平滑停转，停转后释放 WakeLock 并停止重绘省电。
- **`src/OrbRenderer.java` & `src/Orb.java`**：AGSL `RuntimeShader` 共享 GPU 管线，严格实现官方 `lens_photo_frag.glsl` `lens_distortion` + `u_zoom` + 偏心枢轴 `(0, -200)` + `+50%` AOD 饱和度提升 + 程序化对角珠光渐变 + Flyme 风格息屏电池胶囊与充电高亮。
  - **v3.3 零位移修复**：OLED 防烧屏 `drift`（`±15px`）乘以 `motion.clockT` 权重，展开到锁屏时平滑收敛为 `0.000px`，消除 `scale >= 1.239` 快速通道切换瞬间的轻微跳动。
- **`src/QihangWallpaperService.java` & `src/Config.java`**：DirectBoot 安全存储 + 单 `HardwareCanvas` Surface 统一托管 **息屏 / 锁屏 / 桌面** 三态；内置指令仲裁与 `Display.STATE_ON` 亮度同步（唤醒延迟 `25ms` 兜底 `110ms`）；重写 `onComputeColors()` 返回中性蓝色调色板，彻底杜绝 Android 13 莫奈取色将 Hiddify / LSPosed / 输入法染成棕色。
- **`src/Main.java`**：**v3.3 自动三端同步**——在一体化激活态下，“选择图片”或“调整构图”保存后会自动原子写入 `current.png` 并发送 `ACTION_RELOAD`，实时同步 **息屏 + 锁屏 + 桌面** 为同一张图。
- **`src/Hooks.java` & `src/StateSync.java`**：仅适配 Redmi K50 Ultra (`22081212C`) MIUI `V14.0.5.0.TLFCNXM`，勾选 `android`、`com.android.systemui`、`com.miui.aod` 三个作用域，严格 Fail-Open 所有权门禁（切回原生壁纸即自动零介入恢复原生），绝不修改原生指纹/密码/解锁判断：
  - `android`：`AMBIENT_WALLPAPER` 授权、`PowerGroup.setWakefulnessLocked` 零延迟电源前馈、`DisplayPowerState` 灭屏 `STATE_OFF→STATE_DOZE` 与跳过 `ColorFade`、拦截 `com.miui.miwallpaper` 静默重置、MIUI Greezer 防冻结、`WallpaperWindowToken` 压制上层 `MiuiKeyguardPictorialWallpaper`、`WallpaperManagerServiceImpl.isSuperWallpaper`。
  - `com.miui.aod`：打通超级壁纸透明通道，可逆隐藏 `mClockContent` / `mMaskForSuperWallpaper` / `mBlackBg` 与黑色背景层。
  - `com.android.systemui`：`MiuiWallpaperClient` / `MiuiKeyguardWallPaperManager` 隐藏锁屏画报覆盖层、`ScrimController` 在 `AOD`/`PULSING`/`KEYGUARD` 保持透明、`WakefulnessLifecycle` 双冗余休眠/唤醒触发、`DozeServiceHost.updateDozeAfterScreenOff`、`BiometricUnlockController` 只读监听直达桌面、`KeyguardClockContainer` 可逆隐藏（`INVISIBLE` + `alpha=0`，统一方案 A 时钟）。

## 实机验证记录（2026-12-29 · Redmi K50 Ultra / MIUI V14.0.5.0.TLFCNXM）
- **版本演进**：`v3.0`（三作用域单 Surface 上线）→ `v3.1`（修莫奈棕色、Scrim 黑幕突变与 `STATE_ON` 亮度同步）→ `v3.2`（`WallpaperWindowToken` 彻底移除 `MiuiKeyguardPictorialWallpaper` 遮挡 + 消除亮屏时钟闪帧）→ `v3.3`（`drift * clockT` 消除 ±15px 对齐跳动 + 换图/构图三端自动同步）。
- **构建与签名**：3 个 APK 签名均为原 SHA-256 `9c164873...9a4553`，`versionCode=33` / `versionName=3.3`；覆盖安装无需重启，`QihangWallpaperService` 自动重绑（`sys.k50alive.wp=1`）。
- **GPU 离屏回归（`Check.java`）**：`clockSync=1:1 OK`、`frames=36`、`maxRGB=1`、`reversals=60 OK`、`realSettle=OK`。
- **实机画面（`v3.2` / `v3.3` 抓拍）**：息屏球体（含 `100%` 绿色充电电池胶囊）→ 亮屏透镜展开（含统一 `17:28` 时钟）→ 锁屏 → 桌面全程为同一 `QihangWallpaperService` 单 Surface；无旧云朵遮挡、无黑底、无双时钟、晚段展开帧与锁屏帧像素级对齐零位移、Hiddify 与系统图标莫奈颜色正常。
- **稳定性回归（`v3.3`）**：`15` 次开关屏（`2.2s` 息 / `1.6s` 亮）+ `8` 次快速连按（`280~450ms`），`dev.ricodek.k50alive`（`12334`）、`com.android.systemui`（`4521`）、`com.miui.aod`（`5415`）PID 全程未变，零 `AndroidRuntime` 崩溃、零 `K50Alive` 异常告警。
- **待用户日常体验**：光学指纹直达桌面（`AOD → HOME`）、开启密码后的 PIN/密码页自动隐藏时钟、以及切换新照片时的三端实时同步体验。

## 构建与回退
PowerShell 7 下于 `D:\K50Alive\v2` 执行：
- 构建预览与联动：`python build.py`
- 构建 GPU 回归测试：`python build.py --check`
- 回退：在应用内点 **`恢复原生壁纸`** 切换任意普通壁纸，所有 Hook 即自动零介入恢复原生；或在 LSPosed 取消勾选并重启手机。

## 许可声明
Motion 曲线、公式与编译期 stub 参考 HyperAlive / OpenAlive（MIT 声明见 `assets/licenses/`）。
