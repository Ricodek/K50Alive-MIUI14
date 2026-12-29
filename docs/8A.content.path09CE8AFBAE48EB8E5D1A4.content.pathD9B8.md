# K50Alive（启航）技术路线与踩坑复盘

> 目标机型：Redmi K50 Ultra（`22081212C` / `diting`）· `MIUI V14.0.5.0.TLFCNXM` · Android 13（API 33）· `1220×2712 @ 120Hz`  
> 当前版本：`v3.3`（`versionCode=33`）· 系统级单 `Surface` 一体化方案

## 一、技术路线演进

| 阶段 | 核心方案 | 结果 / 淘汰原因 |
| --- | --- | --- |
| `v0.8` | 猜曲线 + `aod`/`systemui` 双临时贴片 | 时钟快于壁纸、糊感偏重、跨进程切换割裂 |
| `v1.0` | 二阶欠阻尼弹簧 + `TileMode.MIRROR` | 唤醒过快且弹簧瞎晃、边缘镜像重影，已弃用 |
| `v2.0` | 官方贝塞尔曲线 + 双进程贴片 | 手感与透镜获认可，但未共享 `Surface`，本质割裂 |
| `v3.0 ~ v3.3` | **单 `Surface` `WallpaperService` + 3 作用域（`android` / `systemui` / `aod`）+ 统一时钟方案 A** | 息屏/锁屏/桌面同一 `HardwareCanvas` Surface 无重建，换图自动三端同步 |

## 二、四层架构与跨进程协同

- **壁纸渲染层**（`QihangWallpaperService` + `OrbRenderer` + `Motion` + `Config`）：单 `Surface` 托管 `AOD` / `LOCK` / `HOME` 三态；DirectBoot 存储；`Choreographer` 120Hz + `STATE_DOZE` `24ms` 安全定时器；`onComputeColors()` 返回中性蓝防莫奈色偏。
- **`android`（`system_server`）**：`AMBIENT_WALLPAPER` 授权、`PowerGroup.setWakefulnessLocked` 零延迟电源前馈、`DisplayPowerState` 灭屏 `1.5s` 重定向 `STATE_OFF→STATE_DOZE` 并跳过 `ColorFade`、防 `com.miui.miwallpaper` 静默重置、MIUI Greezer 防冻结、`WallpaperWindowToken` 合成层压制 `MiuiKeyguardPictorialWallpaper`。
- **`com.miui.aod`**：打通超级壁纸透明通道（`DozeHost.isWallpaperSupportsAmbientMode` / `Utils.isUsingSuperWallpaperStyle` / 拦截 `disableShowWallpaper` 与 `startMaskAnimation`），可逆隐藏 `mClockContent` / `mMaskForSuperWallpaper` / `mBlackBg` 与父链黑底。
- **`com.android.systemui`**：`MiuiWallpaperClient` / `MiuiKeyguardWallPaperManager` 隐藏锁屏画报、`ScrimController` 在 `AOD`/`PULSING`/`KEYGUARD` 全程透明、`WakefulnessLifecycle` 双冗余触发、`BiometricUnlockController` 只读监听直达桌面、`KeyguardClockContainer` 可逆隐藏（`INVISIBLE` + `alpha=0`）。

## 三、关键数学与着色器参数

- **`AOD → LOCK` (`tr0`)**：`scale/y` `950ms` `EXPAND(0.13, 0.04, 0, 1)`、`distortion` `800ms` `DISTORT(0, 0.5, 0, 1)`、`blur` `183ms` `EASE`、`decorAlpha` `33ms`、`speed` `0ms` 立即停转、`photoAngle` `24ms` 最短角归位。
- **`LOCK/HOME → AOD` (`tr1/tr3`)**：`scale/y` `650ms` `COLLAPSE(0.37, 0.04, 0.04, 1)`、`distortion` `650ms`、`blur` `650ms` `BLUR_IN(0.17, 0, 0.83, 1)`、`speed` `650ms` 渐起至 `40°/s`。
- **`AOD → HOME` (`tr2`)**：`scale/y` `1000ms` `CRASH_IN(0, 0, 0, 1)`、`distortion` `900ms`、`blur` `183ms`。
- **`LOCK ↔ HOME` (`tr4/tr5`)**：时钟与上浮 `220ms` 利落淡出。
- **统一时钟**：`clockT = sat((1.24 - scale) / (1.24 - 0.22))`；真实 AOD `1.6s → 3.6s` C¹ 平滑停转后停帧释放 WakeLock。
- **AGSL 光学透镜**：`alpha = distortion / max(scale, 0.0001)`，`distorted = r * (1 - alpha * dot(r, r))`，`uZoom = 1 / (min(scale, 0.5) * 4)`，偏心枢轴 `(0, size.y * 200 / 2712)`，双级柔焦 `veil(305, 3×3)` + `mist(152, 2×4)`（全程 `TileMode.CLAMP`），AOD 饱和度 `+50%` + 纯程序化对角珠光。

## 四、MIUI 14.0.5.0 实机 Dexdump 与 HyperOS 4 差异

HyperOS 4 存在但 **MIUI 14 不存在** 的类/方法（切勿直接照抄）：
- `KeyguardPanelViewController.doWallpaperBlackAnim`
- `DisplayStateShaderController`
- `DozeServiceHostInjector`（MIUI 14 直接在 `DozeServiceHost`）
- `com.miui.keyguard.biometrics.fod.*`（MIUI 14 为 `com.android.keyguard.fod.MiuiGxzwIconView`）
- `WallPaperUtils.isWallpaperSupportsAmbientMode`（MIUI 14 在 `DozeHost`）
- `AODView.setClockViewVisible` / `initMaskView` / `onReuseAodView`
- `android.app.wallpaper.WallpaperDescription`（Android 13 无此类）

## 五、12 个实机踩坑与排雷

1. **`MiuiKeyguardPictorialWallpaper` 盖顶**：仅设 `mAttrs.alpha=0` 无效；必须在 `system_server` Hook `WallpaperWindowToken` 压制可见性 + `systemui` Hook `MiuiWallpaperClient`。
2. **息屏→锁屏末段 ±15px 位移**：OLED `drift` 偏移乘以 `motion.clockT`，在到达 `scale=1.239` 直通分支前平滑归零。
3. **Android 13 莫奈取色把 Hiddify / LSPosed / Gboard 染成棕色**：重写 `onComputeColors()` 返回中性蓝并 `notifyColorsChanged()`；旧值用 `settings delete secure theme_customization_overlay_packages` 清除。
4. **亮屏亮度不同步**：`AOD`/`PULSING`/`KEYGUARD` 全程保持 `ScrimController` 透明 + `DisplayListener` 等 `Display.STATE_ON` 后延迟 `25ms` 起跑展开（最长兜底 `110ms`）。
5. **亮屏闪一帧原生时钟**：`KeyguardClockContainer` 同时设 `alpha=0` 和 `View.INVISIBLE`（停用自动恢复）。
6. **熄屏先闪黑屏**：`DisplayPowerState.setScreenState` 在灭屏 `1.5s` 内将 `STATE_OFF(1)` 重定向为 `STATE_DOZE(3)`，`prepareColorFade` 返回 `false`。
7. **Greezer 冻结壁纸进程**：Hook `AurogonImmobulusMode` / `GreezeManagerService` / `FreezeUtils` + `cgroup.freeze` 主动写 `0`。
8. **重启未解锁黑屏**：`directBootAware="true"` + `createDeviceProtectedStorageContext()`。
9. **弹簧晃动 & 边缘重影**：弃用弹簧、用官方贝塞尔 + `0ms` 停转 + `TileMode.CLAMP`。
10. **换图三端不同步**：激活态下 `Main.saveDraft()` 自动原子写 `current.png` 并发送 `ACTION_RELOAD`。
11. **重生成签名密钥无法覆盖安装**：务必保留原 `keys/local.p12`（**切勿提交至 Git**）。
12. **Shell 调试坑**：Android `toybox grep` 需用 `-E`；PowerShell 传 `adb shell` 含 `$(...)` 时必须用单引号。

## 六、构建、验证与回退

```powershell
# PowerShell 7（需 JDK 21、Python 3、Android SDK platform 34 & build-tools 36.1.0）
python build.py
python build.py --check
adb install -r build\K50Alive-Module.apk
adb shell am instrument -w dev.ricodek.k50alive.preview/dev.ricodek.k50alive.Check
```

- **构建校验**：`v3.3` GPU 离屏检查 `clockSync=1:1 OK`、`frames=36`、`maxRGB=1`、`reversals=60 OK`、`realSettle=OK`；15 次开关屏 + 8 次快速连按三进程 PID 全程未变、零崩溃。
- **三级回退**：应用内点「恢复原生壁纸」切回任意普通壁纸（所有 Hook 自动 Fail-Open 零介入）→ LSPosed 取消勾选重启 → 旧版重编覆盖。

## 许可声明

Motion 曲线、公式与编译期 stub 参考 [OpenAlive](https://github.com/Maga-King/OpenAlive) 与 [HyperAlive](https://github.com/Askt-clot/HyperAlive)（MIT 声明见 `assets/licenses/`）。
