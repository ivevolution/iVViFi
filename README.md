# iVViFi

离线 Android 无线射频与设备诊断工具。纯原生 Java + Android SDK 实现，零第三方依赖，无 `INTERNET` 权限。

- 包名：`com.ivvifi.analyzer`
- 系统要求：Android 8.0 – 15（API 26 – 35）

## 功能

- **Wi-Fi**：连接参数（含最大协商速率、Wi-Fi 7 MLD 及同 SSID 漫游余量与粘滞终端预警）、多 AP 实时左滚信号趋势图（最多 6 个，带时间轴）、自动定时扫描（3s/5s/15s/30s/手动）与系统扫描节流状态提示、2.4G/5G/6G 信道频谱与 CCI/ACI/OBSS 副信道重叠评分推荐、环境聚合汇总视图（8 维度统计与会话重置）、虚拟化 AP 列表（多维筛选与已备注/已跟踪快捷过滤、检出率与 60s 防闪烁统计、物理 AP 同设备分组、随机/本地 MAC 识别、802.11 配置缺陷徽章）、全屏 41 列 AP 详细表（默认启用「精简排障」预设，支持 4 套列预设与拖拽改列、表头点击升降序、MAC 格式切换、纯黑 OLED 底色、锁定选中行、单列复制与长按快捷菜单）、21 类 802.11 IE 解码（含 WPA3 RSNXE、Wi-Fi 6/7 BSS 着色冲突检测、Cisco CCX AP 名、Wi-Fi 7 EHT 静态打孔与 Wi-Fi 6 OBSS-PD 空间复用）与原始 IE 十六进制查看器、802.11mc Wi-Fi RTT 硬件测距、声学盖革寻源、双 AP 差异对比、实时射频事件与漫游流、单 AP 合成 802.11 Beacon `.pcap` 导出、室内热力图（户型图持久化与 IDW 插值）。
- **蜂窝**：4G LTE / 5G NR（NSA/SA）主小区与虚拟化邻区列表监测、双卡切换、频段与 TA 距离估算、基站切换记录。
- **定位**：GNSS 星空图、多星座信噪比、双频（L1/L5）卫星统计与平均 C/N0、首次定位耗时（TTFF）、离线基准点实测误差校验、虚拟化卫星详情表、指南针朝向与航向、离线轨迹记录（支持 KML / GPX 导出）。
- **设备**：SoC / 内存 / 电池 / 屏幕 / 网络接口信息、本机 Wi-Fi 安全与硬件能力矩阵（Wi-Fi RTT / WPA3-SAE / SAE H2E / OWE / Suite-B / DPP），以及按子页按需启停的加速度、陀螺仪、磁力计、气压等传感器实时监测。
- **工具**：射频计算器（FSPL、dBm/mW、信道/频点、EARFCN/NR-ARFCN）、快照记录、CSV / HTML / JSON / KML / GPX 导出、后台监测服务开关、诊断日志。
- **交互**：Tab 跟手滑动切换、卡片长按重排持久化、底层真实数据时间戳刷新显示。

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

[下载APK](https://github.com/ivevolution/iVViFi/releases/download/v0.1.6/iVViFi_v0.1.6.apk)

**由AI协助完成开发**
