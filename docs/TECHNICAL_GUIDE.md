# K50Alive 技术说明

这份文档记录实现方式和实机踩过的坑，供想改代码或移植到其他机型的人参考。普通安装使用看 [README](../README.md) 就够了。

| 项目 | 内容 |
|---|---|
| 目标机型 | Redmi K50 Ultra（22081212C / diting），1220×2712 @ 120Hz |
| 系统 | MIUI V14.0.5.0.TLFCNXM / Android 13（API 33） |
| 当前版本 | v3.3（versionCode 33） |
| 核心思路 | 息屏、锁屏、桌面共用同一个壁纸画面（单 Surface），动画全程不重建、不切换 |

## 方案演进

| 阶段 | 方案 | 结果 |
|---|---|---|
| v0.8 | 猜测动画曲线 + 息屏/锁屏两个临时贴片 | 时钟和壁纸速度对不上，切换割裂 |
| v1.0 | 弹簧动画 + 边缘镜像 | 唤醒时晃动、边缘有重影，弃用 |
| v2.0 | 官方贝塞尔曲线 + 双进程贴片 | 手感和透镜效果对了，但两个画面本质还是拼的 |
| v3.0–v3.3 | **单画面壁纸服务 + 三个 LSPosed 作用域 + 统一时钟** | 三态同一画面，换图自动同步，当前方案 |

## 架构：四部分分工

| 部分 | 负责什么 |
|---|---|
| 壁纸渲染（`QihangWallpaperService`、`OrbRenderer`、`Motion`、`Config`） | 同一个画面托管息屏/锁屏/桌面三态；120Hz 绘制；重启未解锁时也能显示；返回中性蓝色调，避免系统莫奈取色把图标染偏色 |
| `android`（系统服务进程） | 给壁纸息屏显示授权；电源状态零延迟通知；灭屏时跳过黑屏过渡；防止 MIUI 静默重置壁纸；防止系统冻结壁纸进程；压制锁屏画报盖在壁纸上面 |
| `com.miui.aod`（息屏） | 打通超级壁纸的透明通道；隐藏息屏自带的时钟、遮罩和黑底 |
| `com.android.systemui`（系统界面） | 隐藏锁屏画报；锁屏全程保持透明遮罩不闪黑；监听休眠/唤醒和指纹直达桌面；隐藏原生锁屏时钟，统一用壁纸自己的时钟 |

## 动画参数

曲线和时长对齐 OpenAlive / HyperAlive 的官方参数，不用弹簧（无过冲、无唤醒摇晃）。

| 过渡 | 时长 | 说明 |
|---|---|---|
| 息屏 → 锁屏 | 展开 950ms，透镜扭曲 800ms，模糊消退 183ms | 转动立即停止，照片角度 24ms 内归位 |
| 锁屏/桌面 → 息屏 | 收缩 650ms | 转动渐起至 40°/s |
| 息屏 → 桌面（指纹直达） | 展开 1000ms，扭曲 900ms | |
| 锁屏 ↔ 桌面 | 220ms | 时钟淡出 |
| 息屏静止 | 1.6s 后用 2s 平滑停转 | 停转后停止绘制省电 |

时钟和画面严格 1:1 绑定：`clockT = sat((1.24 - scale) / (1.24 - 0.22))`。

透镜效果用 AGSL 着色器实现：径向扭曲 + 缩放 + 偏心枢轴 + 双级柔焦；息屏时饱和度提升 50%，叠加程序化对角珠光渐变。具体公式见 `src/OrbRenderer.java`。

## 注意：MIUI 14 没有这些类

参考 HyperOS 4 的代码时要小心，下面这些在 MIUI 14 上不存在，照抄会直接失效：

- `KeyguardPanelViewController.doWallpaperBlackAnim`
- `DisplayStateShaderController`
- `DozeServiceHostInjector`（MIUI 14 直接在 `DozeServiceHost` 里）
- `com.miui.keyguard.biometrics.fod.*`（MIUI 14 是 `com.android.keyguard.fod.MiuiGxzwIconView`）
- `WallPaperUtils.isWallpaperSupportsAmbientMode`（MIUI 14 在 `DozeHost` 里）
- `AODView.setClockViewVisible` / `initMaskView` / `onReuseAodView`
- `android.app.wallpaper.WallpaperDescription`（Android 13 没有这个类）

## 实机踩坑记录

1. **锁屏画报盖在壁纸上面**：只设透明度无效。必须在系统服务进程压制画报窗口的可见性，同时在系统界面进程隐藏画报。
2. **展开末段跳动 ±15px**：OLED 防烧屏偏移要乘以时钟进度权重，在展开完成前平滑归零。
3. **莫奈取色把部分应用图标染成棕色**：壁纸返回中性蓝色调并通知系统刷新；已被染偏的旧值用 `settings delete secure theme_customization_overlay_packages` 清除。
4. **亮屏亮度不同步**：锁屏全程保持遮罩透明；等屏幕真正点亮后再延迟 25ms 开始展开动画（最长等 110ms 兜底）。
5. **亮屏闪一帧原生时钟**：原生时钟容器要同时设透明和不可见，停用模块时自动恢复。
6. **熄屏先闪一下黑屏**：灭屏 1.5 秒内把关屏状态重定向为息屏状态，并跳过系统的黑屏渐变。
7. **系统冻结壁纸进程**：拦截 MIUI 的冻结机制（Greezer），并主动解冻壁纸进程。
8. **重启未解锁时黑屏**：壁纸服务要声明支持直接启动模式，配置存放在设备加密存储里。
9. **弹簧晃动和边缘重影**：弃用弹簧动画，改用官方贝塞尔曲线；边缘采样用钳制模式不用镜像。
10. **换图后三端不同步**：保存图片时自动写入当前壁纸文件并广播重载，息屏、锁屏、桌面实时同步。
11. **换签名密钥后无法覆盖安装**：签名密钥必须保留原文件（切勿提交到 Git），丢了只能卸载重装。
12. **调试命令小坑**：手机自带 grep 要用 `-E`；PowerShell 里给 `adb shell` 传含 `$(...)` 的命令要用单引号包住。

## 构建与验证

需要 JDK 21、Python 3、Android SDK（platform 34、Build Tools 36.1.0），并设置 `ANDROID_HOME` 环境变量指向 SDK 目录：

```powershell
python build.py           # 构建主程序和预览版
python build.py --check   # 构建 GPU 回归测试
adb install -r build\K50Alive-Module.apk
```

v3.3 验证结果：GPU 离屏检查全部通过（时钟同步、帧数、颜色、方向反转、静止停转）；实机 15 次开关屏 + 8 次快速连按，三个相关进程全程未重启、零崩溃。

## 回退

出问题时按顺序退：

1. 应用内点「恢复原生壁纸」，切回任意普通壁纸，模块自动停止介入
2. 在 LSPosed 里取消勾选，重启手机
3. 重新编译旧版本覆盖安装

## 许可

动画曲线、公式与编译期 stub 参考 [OpenAlive](https://github.com/Maga-King/OpenAlive) 与 [HyperAlive](https://github.com/Askt-clot/HyperAlive)，MIT 许可声明见 `assets/licenses/`。
