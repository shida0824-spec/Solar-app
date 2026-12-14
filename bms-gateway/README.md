# 新埔電池閘道 App（Daly BMS BLE）

裝在新埔太陽能平板上，BLE 直讀三顆達力 BMS，每 30 分鐘把總電壓、壓差、SOC、電流
以 batteries.json 上傳到 shida0824-spec/Solar-app repo，太陽能頁面/APK 新埔區顯示。

## 協定（公開來源）
- GATT service FFF0、notify FFF1、write FFF2（三種協定共用）
- D2 Modbus-over-BLE（H/K/M/S 系列，SMART BMS App 使用）：讀暫存器 0x0000 起，
  總電壓 0x28/10 V、電流 (0x29-30000)/10 A、SOC 0x2A/10 %、壓差 0x38 mV
- 81 Modbus-over-BLE（2024+ 新板）：總電壓 0x38/10、電流 0x39、SOC 0x3A/10、
  壓差 = 最高電芯 0x3E - 最低電芯 0x40 (mV)
- 經典 A5 幀（2022 前）：0x90 總電壓/電流/SOC、0x91 最高/最低電芯電壓
- 來源：fl4p/batmon-ha doc/dev/DALY_PROTOCOL.md（官方 App 反編譯整理）、
  Daly UART/485 Communications Protocol V1.2、Arduino 論壇 ESP32 達力 BLE 實作
- App 依序探測 D2 → 81 → A5，以有回應者為準，log 會顯示原始位元組

## Token
首次開啟貼上 fine-grained PAT（僅 Solar-app repo、Contents 讀寫），只存 App 私有儲存，
不寫入 APK、不進 repo。風險：平板遺失/被 root 時 token 可被取出，但權限僅限此 repo 內容。

## 打包
本機手動打包：bash build.sh（需 ~/workspace/jdk17 與 android-sdk）。
APK 以 debug key 簽名；重裝新版若簽名不同需先移除舊版。
