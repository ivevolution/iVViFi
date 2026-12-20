# iVViFi

离线 Android 无线射频与设备诊断工具。纯原生 Java + Android SDK 实现，零第三方依赖，无 `INTERNET` 权限。

- 包名：`com.ivvifi.analyzer`
- 版本：`0.1.0`
- 系统要求：Android 8.0 – 15（API 26 – 35）
- APK 体积：约 390 KB（含 40,464 条离线 OUI 厂商库）

## 功能

- **Wi-Fi**：连接参数、多 AP 信号趋势跟踪（最多 6 个，带时间轴）、2.4G/5G/6G 信道频谱与推荐、高密度 AP 列表（按信号 / 锁定 SSID）、802.11k/v/r 与 QBSS 负载解析、室内热力图（支持户型图持久化与 IDW 插值）、漫游记录。
- **蜂窝**：4G LTE / 5G NR（NSA/SA）主小区与邻区信号监测、双卡切换、频段与 TA 距离估算、基站切换记录。
- **定位**：GNSS 星空图、多星座信噪比、卫星详情表、指南针朝向与航向、离线轨迹记录（支持 KML / GPX 导出）。
- **设备**：SoC / 内存 / 电池 / 屏幕 / 网络接口信息，以及加速度、陀螺仪、磁力计、气压等传感器实时监测。
- **工具**：射频计算器（FSPL、dBm/mW、信道/频点、EARFCN/NR-ARFCN）、快照记录、CSV / JSON / KML / GPX 导出、后台监测服务开关、诊断日志。

## 权限说明

仅申请本地采集与后台路测所需权限，不申请网络权限：

- `ACCESS_WIFI_STATE` / `CHANGE_WIFI_STATE` / `NEARBY_WIFI_DEVICES`：Wi-Fi 状态与扫描
- `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`：GNSS 定位与 Wi-Fi/基站扫描
- `READ_PHONE_STATE` / `ACCESS_NETWORK_STATE`：蜂窝网络与 SIM 信息
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_LOCATION` / `POST_NOTIFICATIONS`：开启轨迹记录或后台监测时的前台通知

## 从源码构建

本项目刻意不依赖 Gradle，直接通过 Android SDK 命令行工具（`aapt2`、`javac`、`d8`、`zipalign`、`apksigner`）构建，便于轻量编译与审计。

需要 JDK 11+ 与 Android SDK（API 34 `platforms/android-34` 与 `build-tools/34.x`）：

```bash
export ANDROID_SDK=/path/to/android-sdk
./build.sh
```

输出产物位于 `build/iVViFi_v<version>.apk`。

更新离线厂商库（可选）：

```bash
python3 tools/compress_oui.py /path/to/wireshark_manuf assets/oui.bin
```

[下载APK](https://github.com/ivevolution/iVViFi/releases/download/v0.1.1/iVViFi_v0.1.1.apk)

**由AI协助完成开发**
