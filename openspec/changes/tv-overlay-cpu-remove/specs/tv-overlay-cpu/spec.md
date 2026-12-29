## REMOVED Requirements

### Requirement: 浮窗訊號強度右邊顯示整機 CPU 使用率
**Reason**: 小米 MiTV-MSSP3（Android 9）實機上 `/proc/stat`、`dumpsys cpuinfo`、核心閒置統計三個來源全部不可用，
一般 App 無法取得整機 CPU；唯一可行的內建 adb 用戶端途徑風險與維護成本過高，使用者決定移除。
**Migration**: 浮窗改回「日期(星期) 時間 名稱 訊號強度 網速 圓點」，不再顯示 CPU 欄；無資料遷移需求。
