<template>
  <div class="app-container" :class="{ 'tv-mode': isTvMode }">
    <div class="content">

      <div v-if="serverStatus.isActive && !isTvMode" class="transfer-btn-wrapper" style="margin-bottom: 12px; display: flex; justify-content: center; flex-direction: column; align-items: center; gap: 8px;">
        <div class="server-status-card" style="width: 100%; max-width: 320px; background: white; border-radius: 8px; padding: 16px; box-shadow: 0 2px 8px rgba(0,0,0,0.05); border: 1px solid #e2e8f0; display: flex; flex-direction: column; align-items: center; gap: 12px;">
          <div style="display: flex; align-items: center; gap: 6px; width: 100%;">
            <span style="display: inline-block; width: 8px; height: 8px; background-color: #64748b; border-radius: 50%;"></span>
            <span style="font-size: 13px; font-weight: bold; color: #0f172a;">伺服器運行中</span>
            <span style="font-size: 11px; color: #64748b; margin-left: auto;">{{ serverStatus.ip }}</span>
          </div>
          
          <div style="text-align: center; margin: 8px 0; width: 100%;">
            <van-tabs v-if="wifiSsid" v-model:active="activeTab" type="card" color="#0f172a" style="margin-bottom: 8px;">
              <van-tab title=" 1. 連線 Wi-Fi">
                <div style="padding-top: 12px;">
                  <qrcode-vue :value="wifiQrCodeValue" :size="140" level="M" />
                  <p style="font-size: 11px; color: #64748b; margin-top: 8px;">掃描即可自動連上熱點</p>
                </div>
              </van-tab>
              <van-tab title=" 2. 開啟網頁">
                <div style="padding-top: 12px;">
                  <qrcode-vue v-if="serverStatus.ip" :value="serverStatus.ip" :size="140" level="M" />
                  <p style="font-size: 11px; color: #64748b; margin-top: 8px;">連上 Wi-Fi 後掃描開啟</p>
                </div>
              </van-tab>
            </van-tabs>

            <div v-else>
              <p style="font-size: 12px; color: #64748b; margin-bottom: 8px;">請確保 iPad 與本設備連線至同一個 Wi-Fi，然後使用相機掃描</p>
              <qrcode-vue v-if="serverStatus.ip" :value="serverStatus.ip" :size="160" level="M" />
            </div>

            <van-button size="mini" type="primary" plain @click="showWifiModal = true" style="margin-top: 8px;">
               {{ wifiSsid ? '修改 Wi-Fi QR Code 設定' : '設定 Wi-Fi 自動連線 QR Code' }}
            </van-button>
          </div>

          <div style="font-size: 12px; color: #64748b; display: flex; flex-direction: column; width: 100%; padding-top: 8px; border-top: 1px solid #f8fafc;">
            <div style="display: flex; justify-content: space-between;">
              <span>目前傳輸給設備總速度:</span>
              <span style="font-family: monospace; font-weight: bold; color: #64748b;">{{ formattedUploadSpeed }}</span>
            </div>
            
            <div v-if="Object.keys(serverStatus.devices).length > 0" style="margin-top: 4px; border-top: 1px dashed #e2e8f0; padding-top: 4px;">
              <div v-for="(speed, ip) in serverStatus.devices" :key="ip" style="display: flex; justify-content: space-between; margin-left: 8px; margin-top: 2px;">
                <span style="color: #64748b;">{{ ip }}</span>
                <span style="font-family: monospace; font-weight: bold; color: #64748b;">{{ formatSpeedBps(speed) }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
      <van-form @submit="onSubmit" class="download-form" v-show="!isTvMode">
        <!--
          網址輸入框與送出鈕兩平台皆顯示（OpenSpec android-url-input）：Android 原本只能
          從其他 App「分享」網址進來，沒有地方貼上。「開啟資料夾」「連結 Drive」仍只在 Windows。
        -->
        <div style="display: flex; align-items: center; gap: 8px; margin: 0 16px;">
          <van-cell-group inset style="flex: 1; margin: 0;">
            <van-field
              v-model="url"
              name="url"
              placeholder="輸入影音網址，或關鍵字搜尋 YouTube"
              :rules="[]"
              clearable
            />
          </van-cell-group>

          <template v-if="isTauri()">
            <van-button
              size="small"
              plain
              round
              type="primary"
              @click="openDownloadFolder"
              style="padding: 0 10px; flex-shrink: 0;"
            >
              開啟資料夾
            </van-button>
            <!-- 螢幕錄影：F8 全域熱鍵與此按鈕等效（screen-record-f8） -->
            <van-button
              size="small"
              :plain="screenRec.state.value === 'idle'"
              round
              type="primary"
              :loading="screenRec.state.value === 'stopping'"
              :disabled="screenRec.state.value === 'stopping'"
              @click="screenRec.toggle()"
              style="padding: 0 10px; flex-shrink: 0;"
            >
              {{ screenRec.buttonLabel.value }}
            </van-button>
            <van-button
              size="small"
              plain
              round
              :type="driveToken ? 'success' : 'primary'"
              @click="showTokenModal = true"
              style="padding: 0 10px; flex-shrink: 0;"
            >
              {{ driveToken ? 'Drive 已連結' : '連結 Drive' }}
            </van-button>
          </template>
          <!-- native-type="submit" 是功能屬性，視覺收斂 MUST NOT 連它一起拿掉 -->
          <!--
            Android：錄製網頁影片（OpenSpec android-screen-record D9）。用網址欄裡的網址，
            App 開啟網頁、開始錄影、自動播放，播完自動停止並存成 MP4。與送出（下載）是兩個動作。
          -->
          <van-button
            v-if="androidRec.supported"
            size="mini"
            :disabled="androidRec.busy.value"
            title="錄製網頁影片：開啟網址、自動錄影並播放，播完自動存成 MP4"
            aria-label="錄製網頁影片"
            :style="GLYPH_BUTTON_STYLE"
            @click="androidRec.recordWeb(url)"
          >{{ ACTION_GLYPH.record }}</van-button>
          <van-button
            v-if="androidRec.supported"
            size="mini"
            title="已錄好的影片：點一下播放，可刪除"
            aria-label="已錄影片清單"
            style="padding: 0 6px; flex-shrink: 0; font-size: 12px;"
            @click="openRecordings"
          >錄影檔</van-button>
          <!--
            Android：即時鏡頭（OpenSpec live-camera-tv）。手機鏡頭畫面即時顯示在以「投屏」（Miracast）連上的電視，
            同時可錄影；錄影檔存進上面的錄影檔清單。
          -->
          <van-button
            v-if="androidRec.supported"
            size="mini"
            title="即時鏡頭：手機鏡頭畫面即時顯示在投屏連上的電視，可同時錄影"
            aria-label="即時鏡頭"
            style="padding: 0 6px; flex-shrink: 0; font-size: 12px;"
            @click="startLiveCamera"
          >鏡頭</van-button>
          <!--
            Android：投螢幕（OpenSpec screen-mirror-hotspot）。手機螢幕經熱點即時送到電視上的「AVD 鏡頭接收」，
            熱點不會被關；任何 App 的影片都能投，聲音也送到電視（screen-mirror-audio）。投放中再按一次停止。
          -->
          <van-button
            v-if="androidRec.supported"
            size="mini"
            :type="mirrorStatus.active ? 'danger' : 'default'"
            :title="mirrorStatus.active ? '停止投螢幕' : '投螢幕：手機畫面經熱點即時顯示在電視（需電視上的「AVD 鏡頭接收」）'"
            :aria-label="mirrorStatus.active ? '停止投螢幕' : '投螢幕'"
            style="padding: 0 6px; flex-shrink: 0; font-size: 12px;"
            @click="toggleScreenMirror"
          >{{ mirrorStatus.active ? '停投' : '投螢幕' }}</van-button>
          <van-button size="mini" native-type="submit" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.submit }}</van-button>
        </div>
      </van-form>

      <!--
        投螢幕狀態（screen-mirror-hotspot）：投放中或剛結束時顯示一行。
        投放中另有「手機靜音」開關（screen-mirror-av-sync D5）：預設開，切換即時生效，偏好留到下次。
      -->
      <div
        v-if="androidRec.supported && mirrorText"
        :style="`margin: 0 10px 8px; padding: 6px 10px; border-radius: 8px; font-size: 12px; background: ${mirrorStatus.active ? UI_COLOR.okSurface : '#f1f5f9'}; color: ${mirrorStatus.active ? UI_COLOR.ok : '#475569'};`"
      >
        <div>{{ mirrorText }}</div>
        <div
          v-if="mirrorStatus.active"
          style="display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 6px; color: #475569;"
        >
          <span>投螢幕時手機靜音<span style="color: #94a3b8;">（耳機也會安靜）</span></span>
          <van-switch v-model="mirrorMutePhone" size="16px" aria-label="投螢幕時手機靜音" />
        </div>
        <!-- 手機調暗（screen-mirror-dim）：亮度降到最低、螢幕保持亮著（關了電視會跟著停） -->
        <div
          v-if="mirrorStatus.active"
          style="display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 6px; color: #475569;"
        >
          <span>投螢幕時手機調暗<span :style="`color: ${mirrorStatus.dimNote ? '#dc2626' : '#94a3b8'};`">（{{ mirrorStatus.dimNote || '螢幕最暗但不關閉' }}）</span></span>
          <van-switch v-model="mirrorDimPhone" size="16px" aria-label="投螢幕時手機調暗" />
        </div>
      </div>

      <!--
        網頁錄影預覽（OpenSpec android-screen-record D11）：錄製期間每秒更新一張縮圖，下方一行階段文字，
        讓使用者即時看到錄到什麼（卡在登入頁、按鈕沒點到都看得出來）。只有網頁錄影才出現。
      -->
      <div
        v-if="androidRec.previewVisible.value"
        :style="`margin: 0 10px 10px; border: 1px solid ${UI_COLOR.line}; border-radius: 8px; overflow: hidden; background: #000;`"
      >
        <div
          style="position: relative; width: 100%; aspect-ratio: 16 / 9; background: #000;"
          @click="androidRec.tapPreview"
        >
          <img
            v-if="androidRec.previewImage.value"
            :src="androidRec.previewImage.value"
            alt="錄影預覽"
            style="width: 100%; height: 100%; object-fit: contain; display: block;"
          />
          <div
            v-else
            style="position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; color: #94a3b8; font-size: 12px;"
          >等待預覽畫面…</div>
        </div>
        <div :style="`display: flex; align-items: center; gap: 8px; padding: 6px 10px; background: ${UI_COLOR.surface}; font-size: 12.5px; color: ${UI_COLOR.text};`">
          <span style="flex: 1; line-height: 1.4;">{{ androidRec.previewStage.value }}</span>
          <van-button size="mini" plain round :disabled="androidRec.busy.value" @click="androidRec.toggle()">停止</van-button>
        </div>
        <div :style="`padding: 0 10px 6px; background: ${UI_COLOR.surface}; font-size: 11.5px; color: ${UI_COLOR.textMuted};`">
          自動點不到時，直接點上面的預覽畫面（例如「点击试看」），就會幫你點到背景網頁。
        </div>
      </div>

      <div class="control-panel-wrapper" style="padding: 0 10px 10px; margin-bottom: 10px; border-bottom: 1px solid #e2e8f0;" v-show="!isTvMode">
        <!-- 網路狀態（不穩定／離線）：獨立全寬提示列，位於「重整」列上方 -->
        <!--
          不動用唯一的強調色 —— 網路不通是需要注意的狀態，但不是不可逆的
          操作，用紅色會稀釋掉刪檔的警示。改以左側粗邊線加狀態標示表達。
        -->
        <div
          v-if="!networkStatusText.compact"
          :style="`width: 100%; padding: 8px 0 8px 10px; margin-bottom: 10px; display: flex; align-items: center; gap: 10px; font-size: 12.5px; border-left: 3px solid ${UI_COLOR.text}; color: ${UI_COLOR.text};`"
        >
          <span style="font-size: 16px; flex-shrink: 0; line-height: 1;">{{ networkStatusText.icon }}</span>
          <div style="flex: 1; line-height: 1.5;">
            <span style="font-weight: 600; display: block; margin-bottom: 1px;">{{ networkStatusText.main }}</span>
            <span v-if="networkStatusText.sub" :style="`font-size: 11px; color: ${UI_COLOR.textMuted};`">{{ networkStatusText.sub }}</span>
          </div>
          <button
            type="button"
            :style="`flex-shrink: 0; border: none; background: transparent; color: ${UI_COLOR.textMuted}; font-size: 11.5px; padding: 8px 4px; cursor: pointer; white-space: nowrap;`"
            @click="networkStatus.recheck()"
          >重新檢查</button>
        </div>

        <!-- 網路狀態標籤（正常／檢查中，置左，與右側兩排按鈕等高）＋ 重整/清除/刪除/設定、音訊/頻道/快傳/收合 -->
        <div style="display: flex; align-items: stretch; gap: 8px;">
          <!--
            中廣流行／新聞快捷鈕：只放圖示（名稱在 title／aria-label），上下疊放以免佔寬。
            播放中改用狀態色並換成停止圖示，再按一次即停止。
          -->
          <div v-if="!isTauri() && homeRadios.length" style="display: flex; flex-direction: column; justify-content: center; gap: 4px; flex-shrink: 0;">
            <button
              v-for="r in homeRadios"
              :key="r.channelId"
              type="button"
              :title="radioStatus?.playingChannelId === r.channelId ? `停止${r.name}` : `收聽${r.name}`"
              :aria-label="radioStatus?.playingChannelId === r.channelId ? `停止${r.name}` : `收聽${r.name}`"
              :disabled="homeRadioBusy"
              :style="radioStatus?.playingChannelId === r.channelId
                ? `width: 30px; height: 30px; padding: 0; font-size: 15px; line-height: 1; border-radius: 8px; background: ${UI_COLOR.okSurface}; color: ${UI_COLOR.ok}; border: 1px solid ${UI_COLOR.okLine}; cursor: pointer;`
                : `width: 30px; height: 30px; padding: 0; font-size: 15px; line-height: 1; border-radius: 8px; background: transparent; border: 1px solid #e2e8f0; cursor: pointer;`"
              @click="onHomeRadioToggle(r.channelId)"
            >{{ radioStatus?.playingChannelId === r.channelId ? '⏹' : r.icon }}</button>
          </div>
          <div v-if="isTauri() && networkStatusText.compact" style="display: flex; align-items: center; flex-shrink: 0;">
            <!--
              連線正常時保留狀態色。這是全應用程式唯一用於「狀態」的顏色，
              與 `danger` 分屬兩個用途軸（一個說「現在如何」、一個說「按下
              去會怎樣」），兩者不會出現在同一個元素上，故不互相稀釋。
              顏色是輔助 —— 標籤同時帶有文字與形狀標示。
            -->
            <span
              :style="networkStatusState === 'online'
                ? `display: inline-flex; flex-direction: column; align-items: center; justify-content: center; gap: 2px; min-width: 34px; font-size: 11px; line-height: 1.3; text-align: center; padding: 4px 6px; border-radius: 10px; background: ${UI_COLOR.okSurface}; color: ${UI_COLOR.ok}; border: 1px solid ${UI_COLOR.okLine};`
                : `display: inline-flex; flex-direction: column; align-items: center; justify-content: center; gap: 2px; min-width: 34px; font-size: 11px; line-height: 1.3; text-align: center; padding: 4px 6px; color: ${UI_COLOR.textMuted};`"
            >
              <span v-if="networkStatusState === 'checking'" class="ns-spinner"></span>
              <span v-for="(line, i) in networkStatusBadgeLines" :key="i">{{ line }}</span>
            </span>
          </div>

          <div style="display: flex; flex-direction: column; gap: 8px; flex: 1;">
            <!-- 第一排：重整、清除、刪除、設定 (4 顆按鈕) -->
            <div style="display: flex; gap: 8px; justify-content: flex-end;">
              <!--
                Android：手動「連線車機」鈕（OpenSpec car-bluetooth-connect），放在第一排最左邊。
                網路不穩／離線時上方仍有獨立警示列；Windows 版左側仍是網路狀態標籤。
                已連線時用狀態色，並以文字「已連車機」表達，不單靠顏色。寬度比其他鈕窄，
                第二排在同一位置放等寬的空白，兩排按鈕上下對齊。
              -->
              <van-button
                v-if="!isTauri()"
                size="small"
                round
                type="default"
                class="top-ctrl-btn"
                :disabled="carBtConnecting"
                title="連線車機藍牙；連不上會開啟藍牙設定"
                :style="carBt?.connected
                  ? `flex: 0 0 52px !important; max-width: none !important; font-size: 11px !important; background: ${UI_COLOR.okSurface} !important; color: ${UI_COLOR.ok} !important; border-color: ${UI_COLOR.okLine} !important;`
                  : 'flex: 0 0 52px !important; max-width: none !important; font-size: 11px !important;'"
                @click="onCarBtMainButton"
              >
                <span v-if="carBtConnecting" class="ns-spinner"></span>
                <template v-else>{{ carBt?.connected ? '已連車機' : '連線車機' }}</template>
              </van-button>
              <van-button
                size="small"
                round
                type="default"
                @click="batchRetryDownloads"
                class="top-ctrl-btn"
                title="批次重新下載失敗/中止的任務"
              >重整</van-button>
              <van-button
                size="small"
                round
                type="default"
                @click="clearCompleted"
                class="top-ctrl-btn"
                title="清除已完成紀錄"
              >清除</van-button>
              <van-button
                size="small"
                round
                type="default"
                @click="deleteAllFiles"
                class="top-ctrl-btn"
                title="刪除全部實體檔案"
              >刪除</van-button>
              <van-button
                size="small"
                round
                type="default"
                @click="showSettingsModal = true"
                class="top-ctrl-btn"
                title="偏好設定"
              >設定</van-button>
            </div>

            <!-- 第二排：音訊、頻道、快傳、收合 (4 顆按鈕，與第一排垂直精確對齊) -->
            <div style="display: flex; gap: 8px; justify-content: flex-end;">
              <!-- 佔住第一排「連線車機」的寬度，讓兩排其餘按鈕上下對齊 -->
              <!--
                Android：螢幕錄影鈕（OpenSpec android-screen-record）。與第一排「連線車機」同寬，
                取代原本的空白佔位，兩排按鈕仍上下對齊。錄製中顯示 ■ 與計時，再按一次停止。
              -->
              <van-button
                v-if="androidRec.supported"
                size="small"
                round
                type="default"
                :class="['top-ctrl-btn', { 'btn-active': androidRec.active.value }]"
                :disabled="androidRec.busy.value"
                title="錄製手機螢幕，存成 MP4 到 Movies/AVD（時長上限與倒數在偏好設定）"
                style="flex: 0 0 52px !important; max-width: none !important; font-size: 11px !important; padding: 0 !important;"
                @click="androidRec.toggle()"
              >{{ androidRec.buttonLabel.value }}</van-button>
              <span v-else-if="!isTauri()" aria-hidden="true" style="flex: 0 0 52px;"></span>
              <van-button
                size="small"
                round
                type="default"
                :class="['top-ctrl-btn', { 'btn-active': mp3Mode }]"
                @click="mp3Mode = !mp3Mode"
                :title="mp3Mode ? '目前為 MP3 音訊下載模式 (點擊切換為影片)' : '目前為 影片下載模式 (點擊切換為 MP3)'"
              >音訊</van-button>

              <van-button
                size="small"
                round
                type="default"
                class="top-ctrl-btn"
                @click="showChannelModal = true"
                :title="`YouTube 頻道自動追蹤 (${monitoredChannels.length} 個頻道)`"
              >頻道</van-button>

              <van-button
                size="small"
                round
                type="default"
                :class="['top-ctrl-btn', { 'btn-active': serverStatus.isActive }]"
                @click="toggleLocalServer"
                title="開啟/關閉 快傳伺服器"
              >快傳</van-button>

              <van-button
                size="small"
                round
                type="default"
                @click="toggleExpandAll"
                class="top-ctrl-btn"
                :title="isAllExpanded ? '全部收合' : '全部展開'"
              >{{ isAllExpanded ? '收合' : '展開' }}</van-button>
            </div>
          </div>
        </div>
      </div>

      <!-- TV 模式專屬大字體接收端畫面 (未推播時) -->
      <div v-if="isTvMode && remoteTasks.length === 0" class="tv-receiver-screen" style="display: flex; flex-direction: column; justify-content: center; align-items: center; min-height: 60vh; padding: 20px; text-align: center;">
        <h1 style="font-size: 28px; color: #0f172a; margin-bottom: 12px; display: flex; align-items: center; gap: 8px;">
           TV 接收模式運作中
        </h1>
        <p style="font-size: 16px; color: #64748b; margin-bottom: 32px;">請在電腦版 AVD 點擊影片下方的「推播至 TV」並輸入以下 IP</p>
        
        <div v-if="serverStatus.isActive" style="background: white; padding: 24px 36px; border-radius: 16px; box-shadow: 0 4px 12px rgba(0,0,0,0.1); border: 2px solid #64748b;">
          <div style="font-size: 32px; font-weight: bold; font-family: monospace; color: #64748b; letter-spacing: 2px;">
            {{ serverStatus.ip.replace('http://', '').replace(':8080', '') }}
          </div>
          <div style="font-size: 14px; color: #94a3b8; margin-top: 8px;">Port: 8080</div>
        </div>
        <div v-else style="color: #64748b; font-size: 18px; display: flex; align-items: center; gap: 8px;">
          伺服器啟動中...
        </div>

        <van-button size="normal" type="primary" round style="margin-top: 40px;" @click="fetchRemoteTasks">重新讀取本機推播清單</van-button>
      </div>

      <div class="task-list" v-if="isTvMode && remoteTasks.length > 0">
        <!-- TV 模式已連線狀態標頭 -->
        <div style="padding: 16px; background: #f8fafc; border-radius: 12px; margin-bottom: 16px; border: 1px solid #e2e8f0; display: flex; justify-content: space-between; align-items: center; ">
          <div style="display: flex; align-items: center; gap: 8px;">
            <van-icon name="checked" color="#64748b" size="24px" />
            <div style="color: #0f172a; font-size: 16px; font-weight: bold; display: flex; flex-direction: column;">
              <span>已接收電腦端清單 (共 {{ remoteTasks.length }} 個頻道)</span>
              <span v-if="serverStatus.isActive" style="font-size: 12px; font-weight: normal; opacity: 0.8; margin-top: 2px;">
                本機接收端 IP: {{ serverStatus.ip.replace('http://', '').replace(':8080', '') }}
              </span>
            </div>
          </div>
          <van-button size="small" plain round @click="fetchRemoteTasks">
            手動更新
          </van-button>
        </div>
        <div v-for="task in remoteTasks.slice().reverse()" :key="task.id">
          <!-- 一級 Menu 卡片 (Remote ChannelGroupTask 頻道) -->
          <div v-if="task.type === 'channel'" class="task-card status-channel" style="border-left: 4px solid #64748b; background: #f8fafc;">
            <div class="task-header" style="cursor: pointer;" @click="task.expanded = !task.expanded">
              <div class="task-title-group">
                <div class="task-title" style="font-weight: bold; color: #0f172a; display: flex; align-items: center; gap: 6px; font-size: 15px;">
                  <span>{{ task.channelTitle }}</span>
                </div>
              </div>
              <div style="display: flex; gap: 4px; align-items: center;">
                <van-button size="mini" plain round type="primary" @click.stop="task.expanded = !task.expanded" style="padding: 0 8px;">
                  {{ task.expanded ? '▲' : '▼' }}
                </van-button>
              </div>
            </div>

            <!-- 二級 Menu 播放清單列表 (Remote) -->
            <div v-if="task.expanded" class="playlists-container" style="margin-top: 10px; display: flex; flex-direction: column; gap: 10px; padding-left: 8px; border-left: 2px dashed #e2e8f0;">
              <div v-for="playlist in task.playlists" :key="playlist.id" class="playlist-card" style="background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 10px;">
                <div class="playlist-header" style="display: flex; justify-content: space-between; align-items: center; cursor: pointer;" @click="playlist.expanded = !playlist.expanded">
                  <div style="font-weight: 600; color: #0f172a; font-size: 13px; display: flex; align-items: center; gap: 6px;">
                    <span>{{ playlist.playlistTitle }}</span>
                  </div>
                  <div style="display: flex; gap: 4px; align-items: center;">
                    <van-button size="mini" plain round type="primary" style="color: #64748b; border-color: #e2e8f0; padding: 0 8px;" @click.stop="playlist.expanded = !playlist.expanded">
                      {{ playlist.expanded ? '▲' : '▼' }}
                    </van-button>
                  </div>
                </div>

                <!-- 三級 Menu 影片項目列表 (Remote) -->
                <div v-if="playlist.expanded" class="subtasks-container" style="margin-top: 10px; display: flex; flex-direction: column; gap: 8px; padding-left: 8px; border-left: 2px dashed #e2e8f0;">
                  <div v-for="subTask in playlist.subTasks" :key="subTask.id" class="task-card status-success" style="padding: 8px; border: 1px solid #e2e8f0; background: white;">
                    <div class="task-header" style="margin-bottom: 0;">
                      <div class="task-title-group" style="width: 100%;">
                        <div class="task-title" style="font-size: 13px; color: #0f172a; line-height: 1.4;">{{ subTask.title }}</div>
                      </div>
                    </div>
                    <div style="margin-top: 4px; padding: 4px 6px; background: #f8fafc; border-radius: 4px; word-break: break-all; font-size: 10px; color: #64748b; font-family: monospace;">
                       {{ subTask.mediaUri || '(無 mediaUri)' }}
                    </div>
                    <div class="task-footer success-action" style="margin-top: 6px; display: flex; justify-content: space-between; align-items: center;">
                      <div class="footer-meta" style="display: flex; gap: 4px; align-items: center;">
                        <span v-if="subTask.quality" class="quality-badge" :class="'quality-' + subTask.quality.split(' ')[0]">{{ subTask.quality }}</span>
                      </div>
                      <div class="footer-buttons" style="display: flex; gap: 4px;">
                        <van-button size="mini" @click="playVideo(subTask)" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.play }}</van-button>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- TV 模式：單一影片卡片 (Remote Single Task) -->
          <div v-else-if="task.type !== 'channel' && task.status === 'success'" class="task-card status-success" style="padding: 10px; border: 1px solid #e2e8f0; background: white;">
            <div class="task-header" style="margin-bottom: 0;">
              <div class="task-title-group" style="width: 100%;">
                <div class="task-title" style="font-size: 14px; color: #0f172a; line-height: 1.4;">{{ task.title }}</div>
              </div>
            </div>
            <div style="margin-top: 4px; padding: 4px 6px; background: #f8fafc; border-radius: 4px; word-break: break-all; font-size: 10px; color: #64748b; font-family: monospace;">
               {{ task.mediaUri || '(無 mediaUri)' }}
            </div>
            <div class="task-footer success-action" style="margin-top: 6px; display: flex; justify-content: space-between; align-items: center;">
              <div class="footer-meta" style="display: flex; gap: 4px; align-items: center;">
                <span v-if="task.quality" class="quality-badge" :class="'quality-' + task.quality.split(' ')[0]">{{ task.quality }}</span>
              </div>
              <div class="footer-buttons" style="display: flex; gap: 4px;">
                <van-button size="mini" @click="playVideo(task)" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.play }}</van-button>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div class="task-list" v-show="!isTvMode">
        <div v-for="task in tasks.slice().reverse()" :key="task.id">
          <!-- 一級 Menu 卡片 (ChannelGroupTask 頻道) -->
          <div v-if="task.type === 'channel'" class="task-card status-channel" style="border-left: 4px solid #64748b; background: #f8fafc;">
            <div class="task-header" style="cursor: pointer;" @click="task.expanded = !task.expanded">
              <div class="task-title-group">
                <div class="task-title" style="font-weight: bold; color: #0f172a; display: flex; align-items: center; gap: 6px; font-size: 15px;">
                  <span>{{ task.channelTitle }}</span>
                  <van-tag type="primary" plain style="font-size: 10px;">{{ getChannelCompletedCount(task) }}</van-tag>
                </div>
              </div>
              <div style="display: flex; gap: 4px; align-items: center;">
                <van-button size="mini" plain round type="primary" @click.stop="task.expanded = !task.expanded" style="padding: 0 8px;">
                  {{ task.expanded ? '▲' : '▼' }}
                </van-button>
                <van-button size="mini" @click.stop="removeChannelGroup(task.id)" title="清理卡片紀錄" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.remove }}</van-button>
                <van-button size="mini" @click.stop="deleteChannelFiles(task)" title="徹底刪除實體檔案" :style="GLYPH_BUTTON_DANGER_STYLE">{{ ACTION_GLYPH.deleteFile }}</van-button>
              </div>
            </div>

            <!-- 二級 Menu 播放清單列表 -->
            <div v-if="task.expanded" class="playlists-container" style="margin-top: 10px; display: flex; flex-direction: column; gap: 10px; padding-left: 8px; border-left: 2px dashed #e2e8f0;">
              <div v-for="playlist in task.playlists" :key="playlist.id" class="playlist-card" style="background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 10px;">
                <div class="playlist-header" style="display: flex; justify-content: space-between; align-items: center; cursor: pointer;" @click="playlist.expanded = !playlist.expanded">
                  <div style="font-weight: 600; color: #0f172a; font-size: 13px; display: flex; align-items: center; gap: 6px;">
                    <span>{{ playlist.playlistTitle }}</span>
                    <van-tag type="primary" plain style="font-size: 10px; border-color: #e2e8f0; color: #64748b;">{{ getPlaylistCompletedCount(playlist) }}</van-tag>
                  </div>
                  <div style="display: flex; gap: 4px; align-items: center;">
                    <van-button size="mini" plain round type="primary" style="color: #64748b; border-color: #e2e8f0; padding: 0 8px;" @click.stop="playlist.expanded = !playlist.expanded">
                      {{ playlist.expanded ? '▲' : '▼' }}
                    </van-button>
                    <van-button size="mini" @click.stop="removePlaylistGroup(task, playlist.id)" title="清理卡片紀錄" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.remove }}</van-button>
                    <van-button size="mini" @click.stop="deletePlaylistFiles(task, playlist)" title="徹底刪除實體檔案" :style="GLYPH_BUTTON_DANGER_STYLE">{{ ACTION_GLYPH.deleteFile }}</van-button>
                  </div>
                </div>

                <div v-if="!isPlaylistCompleted(playlist)" class="progress-wrapper" style="margin-top: 8px;">
                  <div class="progress-info" style="font-size: 11px;">
                    <span>播放清單整體進度: {{ getPlaylistProgress(playlist) }}%</span>
                  </div>
                  <van-progress :percentage="getPlaylistProgress(playlist)" color="#64748b" stroke-width="6" />
                </div>

                <!-- 三級 Menu 檔案列表 -->
                <div v-if="playlist.expanded" class="sub-tasks-container" style="margin-top: 10px; display: flex; flex-direction: column; gap: 8px; padding-left: 8px; border-left: 2px dashed #e2e8f0;">
                  <div v-for="subTask in playlist.subTasks" :key="subTask.id" class="sub-task-item" style="background: white; padding: 8px 10px; border-radius: 6px; border: 1px solid #e2e8f0;">
                    <div style="display: flex; justify-content: space-between; align-items: flex-start; gap: 8px;">
                      <div style="font-size: 12px; font-weight: 600; color: #0f172a; word-break: break-all;">
                         {{ subTask.title || subTask.url }}
                      </div>
                      <div style="display: flex; gap: 4px; align-items: center; flex-shrink: 0;">
                        <van-tag v-if="subTask.status === 'pending' || subTask.status === 'downloading'" :type="getStatusType(subTask.status)">{{ getStatusText(subTask.status) }}</van-tag>
                        <van-button
                          v-if="subTask.status === 'downloading'"
                          size="mini"
                          type="danger"
                          plain
                          @click="cancelTask(subTask.id)"
                          style="margin-left: 4px; padding: 0 6px; height: 20px; font-size: 11px;"
                        >中止</van-button>
                        <van-button v-if="subTask.status === 'pending' || subTask.status === 'error'" size="mini" @click="removeSubTask(playlist, subTask.id)" title="清除卡片紀錄" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.remove }}</van-button>
                      </div>
                    </div>

                    <div v-if="(subTask.status === 'downloading' || subTask.progress > 0) && subTask.status !== 'success'" class="progress-wrapper" style="margin-top: 6px;">
                      <div class="progress-info" style="font-size: 11px;">
                        <span>{{ subTask.progress }}%</span>
                        <span v-if="subTask.speed" style="color: #64748b; font-weight: bold; font-family: monospace;">{{ subTask.speed }}</span>
                      </div>
                      <van-progress :percentage="subTask.progress" :color="subTask.status === 'error' ? '#64748b' : '#0f172a'" stroke-width="6" />
                    </div>

                    <div v-if="subTask.uploadStatus && subTask.uploadStatus !== 'idle'" class="progress-wrapper upload-wrapper" style="margin-top: 6px;">
                      <div class="progress-info" style="font-size: 11px;">
                        <span>雲端備份: {{ subTask.uploadProgress || 0 }}%</span>
                        <span v-if="subTask.uploadStatus === 'uploading'">上傳中...</span>
                        <span v-if="subTask.uploadStatus === 'success'" style="color: #64748b;">備份成功</span>
                        <span v-if="subTask.uploadStatus === 'error'" style="color: #64748b;">備份失敗</span>
                      </div>
                      <van-progress :percentage="subTask.uploadProgress || 0" :color="subTask.uploadStatus === 'error' ? '#64748b' : '#64748b'" stroke-width="6" />
                      <div v-if="subTask.uploadErrorMsg" class="action-log" style="color: #64748b; font-size: 11px;">
                        <code>{{ subTask.uploadErrorMsg }}</code>
                      </div>
                    </div>

                    <div class="action-log" v-if="subTask.line && subTask.status !== 'success'" style="margin-top: 4px;">
                      <code>{{ subTask.line }}</code>
                    </div>

                    <div class="task-footer success-action" v-if="subTask.status === 'success'" style="margin-top: 6px; display: flex; justify-content: space-between; align-items: center;">
                      <div class="footer-meta" style="display: flex; gap: 4px; align-items: center;">
                        <span v-if="subTask.quality" class="quality-badge" :class="'quality-' + subTask.quality.split(' ')[0]">{{ subTask.quality }}</span>
                        <span v-if="subTask.fileSizeBytes" style="font-size: 11px; color: #94a3b8; font-weight: 500; white-space: nowrap;">{{ formatBytes(subTask.fileSizeBytes) }}</span>
                      </div>
                      <div class="footer-buttons" style="display: flex; gap: 4px;">
                        <van-button size="mini" @click="playVideo(subTask)" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.play }}</van-button>
                        <van-button v-if="canCastToTv" size="mini" @click="castVideo(subTask)" title="在電視上播放" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.cast }}</van-button>
                        <van-button size="mini" @click="uploadToDrive(subTask)" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.upload }}</van-button>
                        <van-button size="mini" @click="removeSubTask(playlist, subTask.id)" title="清除卡片紀錄" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.remove }}</van-button>
                        <van-button size="mini" @click="deleteDownloadedFile(subTask)" title="徹底刪除實體檔案" :style="GLYPH_BUTTON_DANGER_STYLE">{{ ACTION_GLYPH.deleteFile }}</van-button>
                      </div>
                    </div>

                    <div class="task-footer error-action" v-if="subTask.status === 'error'" style="margin-top: 6px; display: flex; justify-content: space-between; align-items: center;">
                      <van-tag type="danger" style="font-size: 10px;">失敗</van-tag>
                      <van-button size="mini" type="danger" plain @click="retryTask(subTask.id)">重試下載</van-button>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- 單一任務卡片 -->
          <div v-else class="task-card" :class="'status-' + task.status">
            <div class="task-header">
              <div class="task-title-group">
                <div v-if="task.title" class="task-title">
                  {{ task.title }}
                </div>
                <span v-if="task.status !== 'success'" class="task-url">{{ task.url }}</span>
              </div>
              <div style="display: flex; flex-direction: column; align-items: flex-end; gap: 6px; flex-shrink: 0;">
                <div class="task-header-actions">
                  <van-tag v-if="task.status === 'pending' || task.status === 'downloading'" :type="getStatusType(task.status)">{{ getStatusText(task.status) }}</van-tag>
                  <van-button
                    v-if="task.status === 'downloading'"
                    size="mini"
                    type="danger"
                    plain
                    @click="cancelTask(task.id)"
                    style="margin-left: 4px; padding: 0 6px; height: 20px; font-size: 11px;"
                  >中止</van-button>
                  <van-button v-if="task.status === 'pending' || task.status === 'error'" size="mini" @click="removeTask(task.id)" title="清除卡片紀錄" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.remove }}</van-button>
                </div>
              </div>
            </div>
            
            <div v-if="(task.status === 'downloading' || task.progress > 0) && task.status !== 'success'" class="progress-wrapper">
              <div class="progress-info">
                <span>{{ task.progress }}%</span>
                <div style="display: flex; gap: 8px;">
                  <span v-if="task.speed" style="color: #64748b; font-weight: bold; font-family: monospace;">{{ task.speed }}</span>
                  <span v-if="task.eta && task.status === 'downloading'">剩餘 {{ task.eta }} 秒</span>
                </div>
              </div>
              <van-progress :percentage="task.progress" :color="task.status === 'error' ? '#64748b' : '#0f172a'" stroke-width="8" />
            </div>

            <div v-if="task.uploadStatus && task.uploadStatus !== 'idle'" class="progress-wrapper upload-wrapper">
              <div class="progress-info">
                <span>雲端備份: {{ task.uploadProgress || 0 }}%</span>
                <span v-if="task.uploadStatus === 'uploading'">上傳中...</span>
                <span v-if="task.uploadStatus === 'success'" style="color: #64748b;">備份成功</span>
                <span v-if="task.uploadStatus === 'error'" style="color: #64748b;">備份失敗</span>
              </div>
              <van-progress :percentage="task.uploadProgress || 0" :color="task.uploadStatus === 'error' ? '#64748b' : '#64748b'" stroke-width="6" />
              <div v-if="task.uploadErrorMsg" class="action-log" style="color: #64748b;">
                <code>{{ task.uploadErrorMsg }}</code>
              </div>
            </div>

            <div class="action-log" v-if="task.line && task.status !== 'success'">
              <code>{{ task.line }}</code>
            </div>
            
            <div class="task-footer success-action" v-if="task.status === 'success'" style="display: flex; justify-content: space-between; align-items: center;">
              <div class="footer-meta" style="display: flex; gap: 4px; align-items: center;">
                <span v-if="task.quality" class="quality-badge" :class="'quality-' + task.quality.split(' ')[0]">{{ task.quality }}</span>
                <span v-if="task.fileSizeBytes" style="font-size: 11px; color: #94a3b8; font-weight: 500; white-space: nowrap;">{{ formatBytes(task.fileSizeBytes) }}</span>
              </div>
              <div class="footer-buttons" style="display: flex; gap: 6px;">
                <van-button size="mini" @click="playVideo(task)" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.play }}</van-button>
                <van-button v-if="canCastToTv" size="mini" @click="castVideo(task)" title="在電視上播放" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.cast }}</van-button>
                <van-button size="mini" @click="uploadToDrive(task)" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.upload }}</van-button>
                <van-button size="mini" @click="removeTask(task.id)" title="清除卡片紀錄" :style="GLYPH_BUTTON_STYLE">{{ ACTION_GLYPH.remove }}</van-button>
                <van-button size="mini" @click="deleteDownloadedFile(task)" title="徹底刪除實體檔案" :style="GLYPH_BUTTON_DANGER_STYLE">{{ ACTION_GLYPH.deleteFile }}</van-button>
              </div>
            </div>
            <div class="task-footer error-action" v-if="task.status === 'error'" style="display: flex; justify-content: space-between; align-items: center;">
              <van-tag type="danger">失敗</van-tag>
              <van-button size="small" type="danger" plain @click="retryTask(task.id)">重試下載</van-button>
            </div>
          </div>
        </div>
      </div>

      <div class="version-text" v-show="false">
        v{{ version }}
      </div>
    </div>

    <van-dialog v-model:show="showTokenModal" :title="isTauri() ? ' Rclone 雲端同步設定' : ' 啟用 0%~100% 實時進度模式'" show-cancel-button confirm-button-text="儲存並啟用" @confirm="saveDriveToken">
      <div style="padding: 16px;">
        <template v-if="isTauri()">
          <p style="font-size: 13px; color: #0f172a; margin-bottom: 10px; line-height: 1.5;">
             <b>提示</b>：Windows 版使用 Rclone 進行永久同步，無需處理 Token 過期問題。
          </p>
          <van-field v-model="driveTokenInput" placeholder="例如: yiichungGDGD:avd" clearable label="Rclone 路徑" label-width="85px" />
        </template>
        <template v-else>
          <p style="font-size: 12px; color: #0f172a; margin-bottom: 10px; line-height: 1.5;">
             <b>提示</b>：若未設定 Token，點擊「雲端備份」會<b>直接呼叫 Google Drive App 上傳</b>（無需任何設定）。
          </p>
          <van-button block type="primary" size="small" style="margin-bottom: 10px;" @click="openOAuthPage">
            點此開啟 Google 官方授權取得網頁
          </van-button>
          <p style="font-size: 11px; color: #94a3b8; margin-bottom: 8px; line-height: 1.4;">
            (點擊授權 -> 登入 Google 帳號 -> 點擊 Exchange 即可複製 Access Token 貼在下方)
          </p>
          <van-field v-model="driveTokenInput" placeholder="請貼上 Access Token (ya29...)" clearable label="Token" />
        </template>
      </div>
    </van-dialog>

    <van-dialog v-model:show="showCastListModal" title="推播清單至 TV" show-cancel-button confirm-button-text="推播" cancel-button-text="取消" @confirm="pushListToTv">
      <div style="padding: 16px;">
        <van-field v-model="targetTvIp" label="TV IP" placeholder="例如: 10.10.11.200" required />
        <div style="font-size: 12px; color: #64748b; margin-top: 8px; text-align: center;">
          請查看 TV 畫面上顯示的 IP 位址。
        </div>
      </div>
    </van-dialog>

    <van-dialog v-model:show="showWifiModal" title=" Wi-Fi 熱點設定" show-cancel-button confirm-button-text="儲存" @confirm="saveWifiConfig">
      <div style="padding: 16px;">
        <p style="font-size: 12px; color: #64748b; margin-bottom: 16px; line-height: 1.5;">
          請輸入您的手機「無線基地台」名稱與密碼。這只會儲存在本機，用來產生 QR Code 讓其他設備能一鍵掃描連線。
        </p>
        <van-cell-group inset style="margin: 0; box-shadow: 0 1px 4px rgba(0,0,0,0.05); border: 1px solid #e2e8f0;">
          <van-field v-model="wifiSsid" label="熱點名稱" placeholder="例如: My_Hotspot" required />
          <van-field v-model="wifiPassword" label="密碼" placeholder="熱點連線密碼" type="password" />
        </van-cell-group>
      </div>
    </van-dialog>

    <van-dialog v-model:show="showSettingsModal" title=" 偏好設定" confirm-button-text="關閉">
      <div style="padding: 12px 16px;">
        <p style="font-size: 13px; color: #64748b; margin-bottom: 8px; font-weight: bold;">
          確認視窗 (防呆)
        </p>
        <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
          <van-cell title="刪除檔案" center>
            <template #right-icon>
              <div style="display: flex; align-items: center; gap: 8px;">
                <span style="font-size: 11px; color: #94a3b8;">全部</span>
                <van-switch v-model="confirmDeleteAll" size="18px" />
                <span style="font-size: 11px; color: #94a3b8; margin-left: 4px;">單一</span>
                <van-switch v-model="confirmDeleteSingle" size="18px" />
              </div>
            </template>
          </van-cell>
          <van-cell title="清除列表" center>
            <template #right-icon>
              <div style="display: flex; align-items: center; gap: 8px;">
                <span style="font-size: 11px; color: #94a3b8;">全部</span>
                <van-switch v-model="confirmClearAll" size="18px" />
                <span style="font-size: 11px; color: #94a3b8; margin-left: 4px;">單一</span>
                <van-switch v-model="confirmClearSingle" size="18px" />
              </div>
            </template>
          </van-cell>
        </van-cell-group>

        <!--
          廣播鬧鐘：僅 Android 提供。此處的 !isTauri() 是「這個平台有沒有這個功能」的
          判斷，不是為了持久化而判斷平台 —— 設定的讀寫一律經插件（見 radioAlarm.ts）。

          結構（design.md D9／D14）：鬧鐘卡片以時間為第一層，展開後是星期與頻道；
          頻道另成一列並附直播鍵；音量一行說明；其餘遵守「正常時安靜、異常才說話」。
        -->
        <template v-if="!isTauri()">
          <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
            鬧鐘
          </p>
          <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
            <div style="padding: 4px 12px 10px;">
              <div
                v-for="alarm in radioAlarm.alarms"
                :key="alarm.id"
                class="radio-alarm-card"
              >
                <div class="radio-alarm-head" @click="toggleRadioExpanded(alarm.id)">
                  <div style="min-width: 0;">
                    <button
                      type="button"
                      class="radio-alarm-time"
                      title="修改時刻"
                      @click.stop="openRadioTimePicker(alarm)"
                    >{{ alarm.time }}</button>
                    <div class="radio-alarm-summary">{{ describeAlarmSummary(alarm, radioAlarm.channels) }}</div>
                  </div>
                  <div class="radio-alarm-head-actions" @click.stop>
                    <span class="radio-alarm-duration">{{ alarm.durationMin }} 分</span>
                    <van-switch
                      :model-value="alarm.enabled"
                      size="18px"
                      :disabled="radioAlarmBusy"
                      @update:model-value="(v: boolean) => onRadioAlarmToggle(alarm.id, v)"
                    />
                    <!--
                      展開的提示。手機上沒有 hover，少了這顆使用者完全看不出卡片能點 ——
                      實測就是找不到移除鍵。
                    -->
                    <button
                      type="button"
                      class="radio-alarm-chevron"
                      :title="radioExpandedId === alarm.id ? '收合' : '展開設定'"
                      @click="toggleRadioExpanded(alarm.id)"
                    >{{ radioExpandedId === alarm.id ? '▲' : '▼' }}</button>
                  </div>
                </div>

                <div v-if="radioExpandedId === alarm.id" class="radio-alarm-body">
                  <div class="radio-alarm-field">
                    <span class="radio-alarm-label">星期</span>
                    <div class="radio-weekdays">
                      <button
                        v-for="day in RADIO_WEEKDAY_ORDER"
                        :key="day"
                        type="button"
                        class="radio-weekday"
                        :class="{ 'radio-weekday--on': hasWeekday(alarm.weekdays, day) }"
                        @click="onRadioWeekdayToggle(alarm.id, day)"
                      >{{ RADIO_WEEKDAY_LABEL[day] }}</button>
                    </div>
                  </div>

                  <div class="radio-alarm-field">
                    <span class="radio-alarm-label">頻道</span>
                    <van-radio-group
                      :model-value="alarm.channelId"
                      direction="horizontal"
                      icon-size="16px"
                      @update:model-value="(v: string) => onRadioAlarmChannel(alarm.id, v)"
                    >
                      <van-radio
                        v-for="channel in radioAlarm.channels"
                        :key="channel.id"
                        :name="channel.id"
                        class="radio-channel-option"
                        checked-color="#0f172a"
                        style="font-size: 13px;"
                      >{{ channel.name }}</van-radio>
                    </van-radio-group>
                  </div>

                  <div class="radio-alarm-field">
                    <span class="radio-alarm-label">時長</span>
                    <van-stepper
                      :model-value="alarm.durationMin"
                      :min="1"
                      :max="180"
                      :step="5"
                      integer
                      input-width="32px"
                      button-size="22px"
                      @update:model-value="(v: number | string) => onRadioDurationChange(alarm.id, v)"
                    />
                    <span style="font-size: 11px; color: #94a3b8;">分</span>
                  </div>

                  <!--
                    移除放成一顆看得到的按鈕，不是角落的一個字元。刪一筆鬧鐘只是設定調整
                    （可以再新增回來），故維持中性色、不加二次確認（design.md D9）。
                  -->
                  <van-button
                    size="small"
                    block
                    plain
                    style="border-color: #e2e8f0; color: #64748b;"
                    :disabled="radioAlarmBusy"
                    @click="removeRadioAlarm(alarm.id)"
                  >移除這筆鬧鐘</van-button>
                </div>
              </div>

              <div v-if="!radioAlarm.alarms.length" style="font-size: 12px; color: #94a3b8; padding: 8px 0;">
                尚未設定鬧鐘
              </div>

              <van-button
                size="small"
                block
                plain
                style="margin-top: 6px; border-color: #e2e8f0; color: #64748b;"
                :disabled="radioAlarmBusy"
                @click="addRadioAlarm"
              >新增鬧鐘</van-button>
            </div>
          </van-cell-group>

          <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
            頻道
          </p>
          <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
            <div style="padding: 2px 12px;">
              <!--
                直播鍵跟著頻道走，不依賴任何鬧鐘 —— 「現在想聽」與「明天要被叫醒」是兩件事。
                播放中同一個位置換成停止（visualLanguage 的 stop），其他頻道維持播放。

                本地檔案頻道（design.md D15）的列上只有短標題與檔案數；檔案明細、改名、移除
                **點進**對話框才看得到 —— 下載的檔名常是整句影片標題，攤在列上會把清單撐爆。
                內建頻道沒有可調的東西，不給點進。
              -->
              <div v-for="channel in radioAlarm.channels" :key="channel.id" class="radio-channel-item">
                <div class="radio-channel-row">
                  <div
                    style="min-width: 0; flex: 1; display: flex; align-items: baseline; gap: 6px;"
                    :style="channel.kind !== 'bcc' ? 'cursor: pointer;' : ''"
                    @click="channel.kind !== 'bcc' && openRadioChannelDetail(channel.id)"
                  >
                    <span style="font-size: 14px; color: #0f172a; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;">{{ channel.name }}</span>
                    <span v-if="describeChannelSummary(channel)" style="font-size: 11px; color: #94a3b8; flex-shrink: 0;">{{ describeChannelSummary(channel) }}</span>
                  </div>
                  <div style="display: flex; align-items: center; gap: 4px; flex-shrink: 0;">
                    <van-button
                      size="mini"
                      :title="radioStatus?.playingChannelId === channel.id ? '停止' : '立即收聽'"
                      :style="GLYPH_BUTTON_STYLE"
                      @click="onRadioLiveToggle(channel.id)"
                    >{{ radioStatus?.playingChannelId === channel.id ? ACTION_GLYPH.stop : ACTION_GLYPH.play }}</van-button>
                    <button
                      v-if="channel.kind !== 'bcc'"
                      type="button"
                      class="radio-alarm-chevron"
                      title="檔案明細與設定"
                      @click="openRadioChannelDetail(channel.id)"
                    >›</button>
                  </div>
                </div>
              </div>
              <div v-if="radioPlayingLabel" style="font-size: 11px; color: #64748b; padding: 4px 0 8px;">
                {{ radioPlayingLabel }}
              </div>
              <!--
                新增本地檔案頻道：選檔清單（全手機 mp3／mp4，D19；清單內可改用系統選檔器）
                多選 → 複製進私有目錄 → 整包寫回。複製期間按鈕顯示忙碌；失敗以文字提示原因，
                不會留下只有部分檔案的頻道。
              -->
              <van-button
                size="small" block plain
                style="margin: 6px 0 8px; border-color: #e2e8f0; color: #64748b;"
                :loading="radioPickBusy"
                loading-text="正在複製檔案…"
                :disabled="radioAlarmBusy || radioPickBusy"
                @click="addRadioFileChannel"
              >新增 mp3／mp4 頻道</van-button>
              <!-- 股票報價頻道：先建一個空頻道，開明細加股票與金鑰（design.md D16） -->
              <van-button
                size="small" block plain
                style="margin: 0 0 8px; border-color: #e2e8f0; color: #64748b;"
                :disabled="radioAlarmBusy || radioPickBusy"
                @click="addRadioStockChannel"
              >新增股票頻道</van-button>
            </div>
          </van-cell-group>

          <van-cell-group inset style="margin: 8px 0 0; border: 1px solid #e2e8f0;">
            <div style="padding: 10px 14px 12px;">
              <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px;">
                <span style="font-size: 14px; color: #0f172a;">音量</span>
                <span style="font-size: 12px; color: #64748b; font-variant-numeric: tabular-nums;">
                  {{ radioAlarm.volumePercent }}%
                </span>
              </div>
              <van-slider
                :model-value="radioAlarm.volumePercent"
                :min="0"
                :max="100"
                :step="5"
                bar-height="3px"
                active-color="#64748b"
                inactive-color="#e2e8f0"
                @change="onRadioVolumeChange"
              />
              <p style="font-size: 11px; color: #94a3b8; margin: 8px 0 0;">
                鬧鐘與直播皆走媒體音量（靜音、勿擾時不會響）。
              </p>
            </div>
          </van-cell-group>

          <!-- 異常才說話：以下三塊在一切正常時什麼都不會出現 -->
          <div
            v-if="radioRegistrationWarning || radioLastFailure || radioWarnings.length"
            style="font-size: 11px; color: #64748b; margin-top: 8px; line-height: 1.6;"
          >
            <div v-if="radioRegistrationWarning">{{ radioRegistrationWarning }}</div>
            <div v-if="radioLastFailure">{{ radioLastFailure }}</div>
            <div v-for="(warning, idx) in radioWarnings" :key="idx">{{ warning }}</div>
            <div style="margin-top: 6px; display: flex; gap: 8px; flex-wrap: wrap;">
              <van-button
                v-if="radioStatus && !radioStatus.exactAlarmAllowed"
                size="mini" plain style="border-color: #e2e8f0; color: #64748b;"
                @click="onRadioOpenExactAlarmSettings"
              >鬧鐘權限設定</van-button>
              <van-button
                v-if="radioStatus && !radioStatus.notificationsGranted"
                size="mini" plain style="border-color: #e2e8f0; color: #64748b;"
                @click="onRadioRequestNotification"
              >重新要求通知權限</van-button>
              <van-button
                v-if="radioRegistrationWarning || radioWarnings.length"
                size="mini" plain style="border-color: #e2e8f0; color: #64748b;"
                @click="onRadioOpenBatterySettings"
              >電池最佳化設定</van-button>
            </div>
          </div>

          <button type="button" class="radio-advanced-toggle" @click="radioAdvanced = !radioAdvanced">
            進階 {{ radioAdvanced ? '▲' : '▼' }}
          </button>
          <div v-if="radioAdvanced" class="radio-advanced">
            <div style="display: flex; gap: 8px;">
              <van-button
                size="small" block plain style="border-color: #e2e8f0; color: #64748b;"
                :disabled="radioAlarmBusy"
                @click="onRadioTest"
              >試播 30 秒</van-button>
              <van-button
                size="small" block plain style="border-color: #e2e8f0; color: #64748b;"
                :disabled="radioAlarmBusy"
                @click="onRadioStop"
              >停止</van-button>
            </div>
            <!--
              自我測試走與早上完全相同的路徑（系統鬧鐘 → 接收器 → 服務）。
              試播證明不了早上會響 —— 它直接啟動播放服務。
            -->
            <van-button
              size="small" block plain
              style="margin-top: 8px; border-color: #e2e8f0; color: #64748b;"
              :disabled="radioAlarmBusy"
              @click="onRadioSelfTest"
            >{{ radioStatus?.selfTestRegistered ? '取消測試鬧鐘' : '兩分鐘後試響一次（可關掉本程式）' }}</van-button>
            <div style="font-size: 11px; color: #64748b; margin-top: 8px; line-height: 1.6;">
              {{ radioSelfTestText }}
            </div>
          </div>
        </template>

        <!--
          車機藍牙（OpenSpec car-bluetooth-connect）：僅 Android。選定的車機由原生端持有，
          鬧鐘響起前先盡力連線；這裡的「立即連線」給上車時手動用（快速設定磚亦同）。
          Android 12 起 App 不能直接叫系統連某台已配對裝置，連不上一律退回開藍牙設定
          讓使用者點一下 —— 介面上不假裝「已自動連上」。
        -->
        <template v-if="!isTauri()">
          <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
            車機藍牙
          </p>
          <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
            <van-cell
              v-if="!carBt?.device"
              title="選擇車機"
              label="鬧鐘響起前先把手機連到車上的藍牙；上車時也可用快速設定的「連線車機」磚"
              is-link
              @click="onCarBtPick"
            />
            <template v-else>
              <van-cell :title="carBt.device.name" :label="carBtStatusText" />
              <!-- 手動連線鈕在主畫面左側（原「網路正常」標籤的位置），這裡只管選擇與清除 -->
              <div style="display: flex; gap: 8px; padding: 4px 12px 10px;">
                <van-button
                  size="small" block plain style="border-color: #e2e8f0; color: #64748b;"
                  :disabled="carBtBusy || carBtConnecting"
                  @click="onCarBtPick"
                >更換</van-button>
                <van-button
                  size="small" block plain style="border-color: #e2e8f0; color: #64748b;"
                  :disabled="carBtBusy || carBtConnecting"
                  @click="onCarBtClear"
                >清除</van-button>
              </div>
              <!--
                自動點選車機：實車 CX501A 不吃 RFCOMM 喚醒，開藍牙設定後由無障礙服務代點。
                開關在系統無障礙設定（App 不能自己開），這裡只顯示狀態並帶過去。
              -->
              <van-cell
                title="自動點選車機"
                :label="carBtAutoTapText"
                :value="carBt.autoTapEnabled ? '已開啟' : '未開啟'"
                is-link
                @click="onCarBtAutoTapSettings"
              />
            </template>
          </van-cell-group>

          <!--
            連線排程：到時間自動盡力連線車機（上班、下班等固定上車時間）。星期與時刻的
            語意同廣播鬧鐘。要先選車機才有意義，所以選了才顯示。
          -->
          <div v-if="carBt?.device" style="margin-top: 10px;">
            <div v-for="entry in carScheduleSorted" :key="entry.id" class="car-schedule-item">
              <div class="car-schedule-head">
                <div class="car-schedule-window" :class="{ 'car-schedule-time--off': !entry.enabled }">
                  <button
                    type="button"
                    class="car-schedule-time"
                    :class="{ 'car-schedule-time--off': !entry.enabled }"
                    title="修改開始時刻"
                    :disabled="carScheduleBusy"
                    @click="openCarScheduleTimePicker(entry, 'start')"
                  >{{ entry.time }}</button>
                  <span class="car-schedule-dash">–</span>
                  <button
                    type="button"
                    class="car-schedule-time"
                    :class="{ 'car-schedule-time--off': !entry.enabled }"
                    :title="`修改結束時刻${entry.endTime <= entry.time ? '（隔日）' : ''}`"
                    :disabled="carScheduleBusy"
                    @click="openCarScheduleTimePicker(entry, 'end')"
                  >{{ entry.endTime }}</button>
                  <span v-if="entry.endTime <= entry.time" class="car-schedule-next-day">隔日</span>
                </div>
                <div class="radio-weekdays" style="flex: 1; justify-content: center;">
                  <button
                    v-for="day in RADIO_WEEKDAY_ORDER"
                    :key="day"
                    type="button"
                    class="radio-weekday"
                    :class="{ 'radio-weekday--on': hasWeekday(entry.weekdays, day) }"
                    :disabled="carScheduleBusy"
                    @click="onCarScheduleWeekday(entry.id, day)"
                  >{{ RADIO_WEEKDAY_LABEL[day] }}</button>
                </div>
                <van-switch
                  :model-value="entry.enabled"
                  size="18px"
                  :disabled="carScheduleBusy"
                  @update:model-value="(v: boolean) => updateCarSchedule(entry.id, { enabled: v })"
                />
                <button
                  type="button"
                  class="car-schedule-remove"
                  title="移除這筆排程"
                  :disabled="carScheduleBusy"
                  @click="removeCarSchedule(entry.id)"
                >×</button>
              </div>
            </div>
            <van-button
              v-if="(carSchedule?.entries.length ?? 0) < MAX_CAR_SCHEDULE_ENTRIES"
              size="small" block plain
              style="border-color: #e2e8f0; color: #64748b; margin-top: 8px;"
              :disabled="carScheduleBusy"
              @click="addCarSchedule"
            >新增連線排程</van-button>
            <!-- 區段內持續嘗試連線、連到就停；正常時安靜：沒有啟用的排程不顯示，精確鬧鐘被關才警告 -->
            <div
              v-if="carScheduleNextText || (carSchedule && !carSchedule.exactAlarmAllowed)"
              style="font-size: 11px; color: #64748b; margin-top: 6px; line-height: 1.6;"
            >
              <div v-if="carScheduleNextText">{{ carScheduleNextText }}</div>
              <div v-if="carSchedule && !carSchedule.exactAlarmAllowed">
                系統目前不允許精確鬧鐘，連線時間可能晚幾分鐘。
              </div>
            </div>
          </div>
          <van-action-sheet
            v-model:show="carBtPickerVisible"
            :actions="carBtPickerActions"
            cancel-text="取消"
            description="已配對的藍牙裝置"
            close-on-click-action
            teleport="body"
            @select="(_action: unknown, index: number) => onCarBtSelect(index)"
          />
        </template>

        <!--
          手錶通知（OpenSpec watch-notify）：僅 Android。手機發一般通知，由小米運動健康轉送到小米手錶。
          開關由原生端持有；失敗類（鬧鐘失敗、車機未連線）本來就有通知，這裡不重複發。
        -->
        <template v-if="!isTauri() && watchSettings">
          <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
            手錶通知
          </p>
          <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
            <van-cell title="手錶通知" label="小米手錶：在小米運動健康的通知設定（App 通知）裡勾選 AVD，手錶就會收到" center>
              <template #right-icon>
                <van-switch
                  :model-value="watchSettings.enabled"
                  size="18px"
                  aria-label="手錶通知"
                  @update:model-value="(v: boolean) => onWatchToggle('enabled', v)"
                />
              </template>
            </van-cell>
            <van-cell title="下載完成／失敗" label="發現新片不通知；頻道批次只在全部跑完時發一則" center>
              <template #right-icon>
                <van-switch
                  :model-value="watchSettings.download"
                  size="18px"
                  :disabled="!watchSettings.enabled"
                  aria-label="下載完成／失敗"
                  @update:model-value="(v: boolean) => onWatchToggle('download', v)"
                />
              </template>
            </van-cell>
            <van-cell title="電視記憶體紅燈" :label="describeTvLine(watchSettings)" center>
              <template #right-icon>
                <van-switch
                  :model-value="watchSettings.tvMemory"
                  size="18px"
                  :disabled="!watchSettings.enabled"
                  aria-label="電視記憶體紅燈"
                  @update:model-value="(v: boolean) => onWatchToggle('tvMemory', v)"
                />
              </template>
            </van-cell>
            <van-cell title="鬧鐘響起" label="早報鬧鐘開始播放時；試播與直播不發" center>
              <template #right-icon>
                <van-switch
                  :model-value="watchSettings.radio"
                  size="18px"
                  :disabled="!watchSettings.enabled"
                  aria-label="鬧鐘響起"
                  @update:model-value="(v: boolean) => onWatchToggle('radio', v)"
                />
              </template>
            </van-cell>
            <van-cell title="車機藍牙連上" label="連線排程或鬧鐘前把車機接回時；本來就連著不發" center>
              <template #right-icon>
                <van-switch
                  :model-value="watchSettings.carBluetooth"
                  size="18px"
                  :disabled="!watchSettings.enabled"
                  aria-label="車機藍牙連上"
                  @update:model-value="(v: boolean) => onWatchToggle('carBluetooth', v)"
                />
              </template>
            </van-cell>
          </van-cell-group>
          <van-button
            size="small" block plain
            style="margin-top: 8px; border-color: #e2e8f0; color: #64748b;"
            :disabled="watchBusy"
            @click="onWatchTest"
          >發一則測試通知</van-button>
          <!-- 異常才說話：通知權限被關時才出現 -->
          <div
            v-if="watchTestText || !watchSettings.notificationsAllowed"
            style="font-size: 11px; color: #64748b; margin-top: 8px; line-height: 1.6;"
          >
            <div v-if="!watchSettings.notificationsAllowed">AVD 的通知目前被關閉，手錶收不到；按上方測試會要求開啟</div>
            <div v-if="watchTestText">{{ watchTestText }}</div>
          </div>
        </template>

        <!--
          NFC 讀卡機：僅 Android 提供（design.md D4）。讀卡只在彈窗開著時進行，
          進入點的 label 寫明要先開啟；「請將卡片靠近」只在彈窗內、且只在能讀卡時顯示。
        -->
        <template v-if="!isTauri()">
          <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
            螢幕錄影
          </p>
          <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
            <van-cell title="錄製聲音" label="內部音訊＝錄手機播放的聲音（影片原聲，需 Android 10 以上，錄網頁時會多一次螢幕擷取授權）；麥克風＝錄旁白與環境聲" center>
              <template #right-icon>
                <select
                  v-model="recordAudioMode"
                  aria-label="錄製聲音來源"
                  style="font-size: 13px; padding: 4px 6px; border: 1px solid #e2e8f0; border-radius: 6px; background: #fff; color: #0f172a;"
                >
                  <option value="off">不錄聲音</option>
                  <option value="internal">內部音訊</option>
                  <option value="mic">麥克風</option>
                </select>
              </template>
            </van-cell>
            <van-cell title="錄製時手機靜音" label="只對內部音訊有效：開始錄時把媒體音量調成 0，存下來的檔案仍有聲音，結束後自動還原。媒體音量是全手機共用的，所以你中途調大音量，影片聲音也會出來" center>
              <template #right-icon>
                <van-switch v-model="recordMute" size="18px" :disabled="recordAudioMode !== 'internal'" aria-label="錄製時手機靜音" />
              </template>
            </van-cell>
            <van-cell title="錄的時候鎖住音量" label="打開後，錄製中不管怎麼調大音量都會立刻壓回 0（其他 App 的媒體聲音也會一起靜音）；關閉則只在開始時靜音，之後不干涉你的音量" center>
              <template #right-icon>
                <van-switch v-model="recordMuteLock" size="18px" :disabled="recordAudioMode !== 'internal' || !recordMute" aria-label="錄的時候鎖住音量" />
              </template>
            </van-cell>
            <van-cell title="網頁影片從第幾秒開始" label="錄到一半失敗要接著錄時填：輸入秒數（如 330）或 分:秒（如 5:30）；留空＝從頭。存檔成功後自動清空" center>
              <template #right-icon>
                <input
                  v-model.trim="recordStartAt"
                  type="text"
                  inputmode="text"
                  placeholder="例 5:30"
                  aria-label="網頁影片起始時間"
                  style="width: 76px; text-align: right; font-size: 14px; padding: 4px 6px; border: 1px solid #e2e8f0; border-radius: 6px;"
                />
              </template>
            </van-cell>
            <van-cell title="時長上限" label="輸入分鐘數，時間到自動停止並存檔；0 或留空＝不限（最多 720）" center>
              <template #right-icon>
                <span style="display: inline-flex; align-items: center; gap: 4px; font-size: 13px; color: #64748b;">
                  <input
                    v-model.number="recordMaxMinutes"
                    type="number"
                    inputmode="numeric"
                    min="0"
                    :max="RECORD_MAX_MINUTES_LIMIT"
                    step="1"
                    placeholder="不限"
                    aria-label="錄影時長上限（分鐘）"
                    style="width: 64px; font-size: 14px; padding: 4px 6px; text-align: right;"
                    @blur="recordMaxMinutes = sanitizeMaxMinutes(recordMaxMinutes)"
                  />
                  分鐘
                </span>
              </template>
            </van-cell>
            <van-cell title="開始倒數" label="輸入秒數，授權後等這麼久再開錄；0 或留空＝立即（最多 30）" center>
              <template #right-icon>
                <span style="display: inline-flex; align-items: center; gap: 4px; font-size: 13px; color: #64748b;">
                  <input
                    v-model.number="recordDelaySec"
                    type="number"
                    inputmode="numeric"
                    min="0"
                    :max="RECORD_DELAY_SECONDS_LIMIT"
                    step="1"
                    placeholder="立即"
                    aria-label="錄影開始倒數（秒）"
                    style="width: 64px; font-size: 14px; padding: 4px 6px; text-align: right;"
                    @blur="recordDelaySec = sanitizeDelaySeconds(recordDelaySec)"
                  />
                  秒
                </span>
              </template>
            </van-cell>
          </van-cell-group>

                  <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
            NFC 讀卡機
          </p>
          <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
            <van-cell title="NFC 讀卡機" label="開啟後將門禁卡靠近手機背面，顯示卡號" is-link @click="showNfcReader = true" />
          </van-cell-group>
        </template>

        <p style="font-size: 13px; color: #64748b; margin-top: 12px; margin-bottom: 8px; font-weight: bold;">
          診斷
        </p>
        <van-cell-group inset style="margin: 0 0 16px 0; border: 1px solid #e2e8f0;">
          <van-cell
            title="錯誤紀錄"
            :value="errorLog.length ? `${errorLog.length} 筆` : '無'"
            is-link
            @click="showErrorLogModal = true"
          />
        </van-cell-group>

        <p style="font-size: 13px; color: #64748b; margin-bottom: 8px; font-weight: bold;">
          版本與更新
        </p>
        <van-cell-group inset style="margin: 0; border: 1px solid #e2e8f0;">
          <van-cell title="App 版本" :value="`v${version}`" is-link @click="handleManualCheckUpdate" />
          <van-cell title="yt-dlp" :value="ytDlpVersion" :label="`更新: ${ytDlpLastUpdate}`" is-link @click="handleManualUpdateYtDlp" title-style="flex: none; margin-right: 16px;" />
          <van-cell title="開啟 App 時檢查更新" center label="每次打開 App 自動查有沒有新版；關閉後只能手動點上面的「App 版本」檢查">
            <template #right-icon>
              <van-switch v-model="updateCheckOnStartup" size="18px" aria-label="開啟 App 時檢查更新" />
            </template>
          </van-cell>
          <van-cell title="有新版直接更新" center label="發現新版時不用再按「立即更新」，直接下載並安裝（Android 12 以上直接裝好；更舊的系統仍需在安裝畫面按確認）">
            <template #right-icon>
              <van-switch v-model="updateAutoInstall" size="18px" :disabled="!updateCheckOnStartup" aria-label="有新版直接更新" />
            </template>
          </van-cell>
          <!-- 背景自動更新（OpenSpec app-auto-update）：僅 Android，開關由原生端持有 -->
          <van-cell
            v-if="!isTauri() && autoUpdateSettings"
            title="背景自動更新"
            center
            :label="describeAutoUpdate(autoUpdateSettings)"
          >
            <template #right-icon>
              <van-switch
                :model-value="autoUpdateSettings.autoUpdate"
                size="18px"
                aria-label="背景自動更新"
                @update:model-value="onAutoUpdateToggle"
              />
            </template>
          </van-cell>
          <van-cell title="測試版更新" center label="Pre-release">
            <template #right-icon>
              <van-switch v-model="testModeEnabled" size="18px" />
            </template>
          </van-cell>
          <!-- 給別人掃的 QR code：指向最新版 APK 本身，只在 Android 提供（design.md D1／D2） -->
          <van-cell v-if="!isTauri()" title="分享下載連結" label="QR code 給別人掃，直接下載最新版 APK" is-link @click="openShareDownload" />
        </van-cell-group>
      </div>
    </van-dialog>

    <van-dialog
      v-model:show="showShareDownloadModal"
      title="下載最新版"
      show-cancel-button
      confirm-button-text="複製連結"
      cancel-button-text="關閉"
      :before-close="onShareDownloadClose"
      style="max-width: 320px; width: 86%;"
    >
      <div style="padding: 16px 20px 8px; display: flex; flex-direction: column; align-items: center; gap: 10px;">
        <!-- 正在向 GitHub 查最新 APK 時先不畫 QR code：畫了退回網址再換掉，對方可能已經掃了 -->
        <div v-if="shareDownloadLoading" style="height: 180px; display: flex; align-items: center;">
          <van-loading size="24px" />
        </div>
        <qrcode-vue v-else :value="shareDownloadUrl" :size="180" level="M" />
        <p style="font-size: 12px; color: #64748b; margin: 0; text-align: center; line-height: 1.6;">
          {{ shareDownloadHint }}
        </p>
        <p style="font-size: 11px; color: #94a3b8; margin: 0; word-break: break-all; text-align: center;">{{ shareDownloadUrl }}</p>
      </div>
    </van-dialog>

    <!-- 富果 API 金鑰 QR code（fugle-key-qrcode）：不顯示金鑰全文，60 秒自動關閉 -->
    <van-dialog
      v-model:show="showFugleKeyQr"
      title="富果 API 金鑰"
      confirm-button-text="關閉"
      style="max-width: 320px; width: 86%;"
      @confirm="closeFugleKeyQr"
    >
      <div style="padding: 16px 20px 8px; display: flex; flex-direction: column; align-items: center; gap: 10px;">
        <qrcode-vue v-if="fugleKeyQrValue" :value="fugleKeyQrValue" :size="200" level="M" />
        <p style="font-size: 12px; color: #64748b; margin: 0; text-align: center; line-height: 1.6;">
          用另一台裝置「掃一掃」取得金鑰
        </p>
        <p style="font-size: 12px; color: #d03050; margin: 0; text-align: center;">金鑰不可截圖或讓別人掃描</p>
        <p style="font-size: 11px; color: #94a3b8; margin: 0;">{{ fugleKeyQrRemaining }} 秒後自動關閉</p>
      </div>
    </van-dialog>

    <!--
      本地檔案頻道的明細：名稱、檔案清單（依播放順序）、移除。從頻道列點進來（design.md D15）。
      檔案清單可編輯（D18）：每個檔案 ▴／▾ 調整順序、× 移除（至少留一個），清單下方可再加入檔案。
    -->
    <van-dialog
      v-model:show="showRadioChannelDetail"
      :title="radioChannelDetail?.name || '頻道'"
      confirm-button-text="關閉"
      :close-on-click-overlay="true"
      style="max-width: 360px; width: 88%;"
    >
      <div v-if="radioChannelDetail" style="padding: 12px 16px 4px;">
        <div class="radio-alarm-field">
          <span class="radio-alarm-label">名稱</span>
          <van-field
            v-model="radioChannelNameDraft"
            placeholder="頻道名稱"
            maxlength="40"
            style="padding: 4px 8px; flex: 1;"
            @blur="renameRadioChannel(radioChannelDetail.id)"
            @keyup.enter="renameRadioChannel(radioChannelDetail.id)"
          />
        </div>
        <template v-if="radioFileDetail">
          <div style="font-size: 12px; color: #64748b; margin: 10px 0 4px;">
            檔案（{{ radioFileDetail.files.length }} 個，依播放順序）
          </div>
          <ol class="radio-channel-files">
            <li v-for="(file, index) in radioFileDetail.files" :key="file.path">
              <div style="display: flex; justify-content: space-between; align-items: center; gap: 6px;">
                <span style="flex: 1; min-width: 0;">{{ file.displayName }}</span>
                <span style="display: flex; gap: 4px; flex-shrink: 0;">
                  <van-button
                    size="mini" :style="GLYPH_BUTTON_STYLE" title="往前移一格"
                    :disabled="radioAlarmBusy || radioPickBusy || index === 0"
                    @click="moveRadioChannelFile(radioFileDetail.id, index, -1)"
                  >{{ ACTION_GLYPH.moveUp }}</van-button>
                  <van-button
                    size="mini" :style="GLYPH_BUTTON_STYLE" title="往後移一格"
                    :disabled="radioAlarmBusy || radioPickBusy || index === radioFileDetail.files.length - 1"
                    @click="moveRadioChannelFile(radioFileDetail.id, index, 1)"
                  >{{ ACTION_GLYPH.moveDown }}</van-button>
                  <van-button
                    size="mini" :style="GLYPH_BUTTON_STYLE" title="移除這個檔案"
                    :disabled="radioAlarmBusy || radioPickBusy"
                    @click="removeRadioChannelFile(radioFileDetail.id, file.path)"
                  >{{ ACTION_GLYPH.remove }}</van-button>
                </span>
              </div>
            </li>
          </ol>
          <van-button
            size="small" block plain
            style="margin-top: 8px; border-color: #e2e8f0; color: #64748b;"
            :loading="radioPickBusy"
            loading-text="正在複製檔案…"
            :disabled="radioAlarmBusy || radioPickBusy"
            @click="addFilesToRadioChannel(radioFileDetail.id)"
          >加入檔案</van-button>
        </template>
        <template v-if="radioStockDetail">
          <!--
            金鑰是全域設定（所有股票頻道共用），放在這裡是因為第一次建股票頻道的人在這裡才會需要它。
            失焦即寫回原生端；不在畫面上回顯全文。
          -->
          <div class="radio-alarm-field" style="margin-top: 8px;">
            <span class="radio-alarm-label">金鑰</span>
            <van-field
              v-model="radioFugleKeyDraft"
              type="password"
              placeholder="富果 API 金鑰（developer.fugle.tw 申請）"
              style="padding: 4px 8px; flex: 1;"
              @blur="saveFugleApiKey"
              @keyup.enter="saveFugleApiKey"
            />
            <!-- 以 QR code 把金鑰交給其他裝置（fugle-key-qrcode） -->
            <van-button size="small" title="以 QR code 顯示金鑰，給其他裝置掃描" @click="openFugleKeyQr">QR</van-button>
          </div>
          <div style="font-size: 12px; color: #64748b; margin: 10px 0 4px;">
            股票（{{ radioStockDetail.stocks.length }} 支，依念的順序）
          </div>
          <ol class="radio-channel-files">
            <li v-for="item in radioStockDetail.stocks" :key="item.symbol" style="display: flex; justify-content: space-between; align-items: center; gap: 8px;">
              <span>{{ describeStock(item) }}</span>
              <van-button size="mini" :style="GLYPH_BUTTON_STYLE" title="移除這支股票" :disabled="radioAlarmBusy" @click="removeStockFromChannel(radioStockDetail.id, item.symbol)">{{ ACTION_GLYPH.remove }}</van-button>
            </li>
          </ol>
          <div style="display: flex; gap: 6px; align-items: center; margin-top: 8px;">
            <van-field
              v-model="radioStockSymbolDraft"
              placeholder="代號或名稱，如 2330、台積電"
              maxlength="20"
              style="padding: 4px 8px; flex: 1;"
              @keyup.enter="addStockToChannel(radioStockDetail.id)"
            />
            <van-button
              size="small" plain
              style="border-color: #e2e8f0; color: #64748b;"
              :loading="radioStockLookupBusy"
              :disabled="radioAlarmBusy || radioStockLookupBusy"
              @click="addStockToChannel(radioStockDetail.id)"
            >加入</van-button>
          </div>
          <div class="radio-alarm-field" style="margin-top: 10px;">
            <span class="radio-alarm-label">股票間</span>
            <van-stepper
              :model-value="radioStockDetail.pauseSeconds"
              :min="1"
              :max="600"
              :step="1"
              integer
              input-width="56px"
              button-size="26px"
              :disabled="radioAlarmBusy"
              @change="(v: number | string) => onStockPauseChange(radioStockDetail!.id, 'pauseSeconds', v)"
            />
            <span style="font-size: 12px; color: #64748b;">秒</span>
          </div>
          <div class="radio-alarm-field" style="margin-top: 6px;">
            <span class="radio-alarm-label">下一輪</span>
            <van-stepper
              :model-value="radioStockDetail.roundPauseSeconds"
              :min="1"
              :max="600"
              :step="1"
              integer
              input-width="56px"
              button-size="26px"
              :disabled="radioAlarmBusy"
              @change="(v: number | string) => onStockPauseChange(radioStockDetail!.id, 'roundPauseSeconds', v)"
            />
            <span style="font-size: 12px; color: #64748b;">秒</span>
          </div>
          <!-- 聲音與語速是全域設定（這支手機上有哪些聲音，不隨頻道而異），放在這裡是因為只有股票頻道用得到 -->
          <div class="radio-alarm-field" style="margin-top: 6px;">
            <span class="radio-alarm-label">聲音</span>
            <van-button
              size="small" plain
              style="flex: 1; border-color: #e2e8f0; color: #0f172a; justify-content: space-between;"
              :loading="radioVoicesBusy"
              :disabled="radioAlarmBusy || radioVoicesBusy"
              @click="openRadioVoicePicker"
            >{{ radioCurrentVoiceLabel }}</van-button>
          </div>
          <div class="radio-alarm-field" style="margin-top: 6px;">
            <span class="radio-alarm-label">語速</span>
            <van-stepper
              :model-value="radioAlarm.ttsSpeechRate"
              :min="0.5"
              :max="2"
              :step="0.1"
              :decimal-length="1"
              input-width="56px"
              button-size="26px"
              :disabled="radioAlarmBusy"
              @change="onTtsSpeechRateChange"
            />
            <span style="font-size: 12px; color: #64748b;">倍</span>
          </div>
          <p style="font-size: 11px; color: #94a3b8; margin: 8px 0 0;">
            鬧鐘時間到會抓最新報價，逐支念「名稱 價格」；股票之間停「股票間」秒數，念完最後一支停「下一輪」秒數再從頭念，直到時長結束。
          </p>
        </template>
        <van-button
          size="small" block plain
          style="margin-top: 10px; border-color: #e2e8f0; color: #64748b;"
          :disabled="radioAlarmBusy"
          @click="removeRadioChannel(radioChannelDetail.id)"
        >移除這個頻道</van-button>
      </div>
    </van-dialog>

    <!-- 選檔清單：全手機的 mp3／mp4，預設日期新到舊（design.md D19）。在頻道明細之後宣告，疊在它上面 -->
    <RadioMediaPicker
      v-if="!isTauri()"
      v-model:show="showRadioMediaPicker"
      :title="radioMediaPickerTitle"
      :busy="radioPickBusy"
      :existing-names="radioMediaExistingNames"
      @confirm="onRadioMediaConfirm"
      @system-picker="onRadioMediaSystemPicker"
    />

    <van-popup v-model:show="showCarScheduleTimePicker" position="bottom" round>
      <van-time-picker
        v-model="carScheduleTimeDraft"
        :title="carScheduleTimePickerField === 'end' ? '結束時刻' : '開始時刻'"
        :columns-type="['hour', 'minute']"
        @confirm="onCarScheduleTimeConfirm"
        @cancel="showCarScheduleTimePicker = false"
      />
    </van-popup>

    <van-popup v-model:show="showRadioTimePicker" position="bottom" round>
      <van-time-picker
        v-model="radioTimeDraft"
        title="修改時刻"
        :columns-type="['hour', 'minute']"
        @confirm="onRadioTimeConfirm"
        @cancel="showRadioTimePicker = false"
      />
    </van-popup>

    <!--
      NFC 讀卡機（design.md D4）：三種狀態互斥 —— 不支援／已關閉／可讀卡，
      無法讀卡時不出現「請將卡片靠近」。Reader Mode 由 watch(showNfcReader) 開關。
    -->
    <!-- 已錄影片清單（OpenSpec android-screen-record D13）：點列播放，× 刪除 -->
    <van-popup v-model:show="showRecordings" position="bottom" round closeable :style="{ maxHeight: '85vh' }">
      <div style="padding: 20px 16px 24px;">
        <div style="font-size: 16px; font-weight: bold; color: #0f172a; margin-bottom: 4px;">已錄影片</div>
        <div style="font-size: 12px; color: #64748b; margin-bottom: 8px;">存放在 Movies/AVD。點一下用手機的播放器開啟。</div>
        <div v-if="androidRec.recordings.value.length" style="display: flex; align-items: center; gap: 8px; margin-bottom: 8px;">
          <van-button size="mini" plain round @click="androidRec.toggleSelecting()">{{ androidRec.selecting.value ? '完成' : '選取' }}</van-button>
          <template v-if="androidRec.selecting.value">
            <van-button size="mini" plain round @click="androidRec.toggleSelectAll()">{{ androidRec.allSelected.value ? '取消全選' : '全選' }}</van-button>
            <span style="flex: 1;"></span>
            <van-button
              size="mini"
              round
              :disabled="!androidRec.selectedIds.value.length"
              :style="`border-color: ${UI_COLOR.danger}; color: ${UI_COLOR.danger}; background: #fff;`"
              @click="androidRec.deleteSelected()"
            >刪除所選 ({{ androidRec.selectedIds.value.length }})</van-button>
          </template>
        </div>
        <div v-if="androidRec.recordingsLoading.value && !androidRec.recordings.value.length" style="padding: 24px 0; text-align: center; color: #94a3b8; font-size: 13px;">讀取中…</div>
        <div v-else-if="!androidRec.recordings.value.length" style="padding: 24px 0; text-align: center; color: #94a3b8; font-size: 13px;">還沒有錄好的影片</div>
        <div v-else style="max-height: 60vh; overflow-y: auto;">
          <div
            v-for="item in androidRec.recordings.value"
            :key="item.id"
            :style="`display: flex; align-items: center; gap: 10px; padding: 10px 0; border-bottom: 1px solid ${UI_COLOR.line};`"
          >
            <input
              v-if="androidRec.selecting.value"
              type="checkbox"
              :checked="androidRec.selectedIds.value.includes(item.id)"
              :aria-label="`選取 ${item.name}`"
              style="width: 20px; height: 20px; flex-shrink: 0;"
              @change="androidRec.toggleSelected(item.id)"
            />
            <div
              style="flex: 1; min-width: 0; cursor: pointer;"
              @click="androidRec.selecting.value ? androidRec.toggleSelected(item.id) : androidRec.playRecording(item)"
            >
              <div style="font-size: 14px; color: #0f172a; word-break: break-all;">{{ ACTION_GLYPH.play }} {{ item.name }}</div>
              <div style="font-size: 12px; color: #64748b; margin-top: 2px;">{{ describeRecordingItem(item) }}</div>
            </div>
            <van-button
              v-if="!androidRec.selecting.value && canCastToTv"
              size="mini"
              :title="`在電視上播放 ${item.name}`"
              :aria-label="`投影 ${item.name} 到電視`"
              :style="GLYPH_BUTTON_STYLE"
              @click="castRecording(item)"
            >{{ ACTION_GLYPH.cast }}</van-button>
            <van-button
              v-if="!androidRec.selecting.value"
              size="mini"
              :title="`刪除 ${item.name}`"
              :aria-label="`刪除 ${item.name}`"
              :style="GLYPH_BUTTON_DANGER_STYLE"
              @click="androidRec.deleteRecording(item)"
            >{{ ACTION_GLYPH.deleteFile }}</van-button>
          </div>
        </div>
      </div>
    </van-popup>

    <van-popup v-model:show="showNfcReader" position="bottom" round closeable :style="{ maxHeight: '85vh' }">
      <div style="padding: 20px 16px 24px;">
        <div style="font-size: 16px; font-weight: bold; color: #0f172a; margin-bottom: 12px;">NFC 讀卡機</div>

        <div v-if="!nfcStatus.supported" style="font-size: 14px; color: #64748b; padding: 12px 0;">
          此裝置不支援 NFC
        </div>
        <div v-else-if="!nfcStatus.enabled" style="padding: 4px 0;">
          <div style="font-size: 14px; color: #64748b; margin-bottom: 10px;">NFC 已關閉，請先在系統設定開啟。</div>
          <van-button size="small" type="primary" @click="openNfcSettings">前往設定</van-button>
        </div>
        <div v-else style="font-size: 14px; color: #64748b; padding: 4px 0;">
          請將卡片靠近手機背面
          <div style="font-size: 11px; color: #94a3b8; margin-top: 4px;">僅支援 13.56 MHz 卡片（Mifare、DESFire 等）；125 kHz 低頻卡讀不到</div>
        </div>

        <div v-if="nfcCurrentUid" style="margin-top: 16px; padding: 14px 12px; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px;">
          <div style="font-size: 11px; color: #64748b; margin-bottom: 6px;">卡號（UID，Hex 正序）</div>
          <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px;">
            <div style="font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 28px; font-weight: bold; letter-spacing: 2px; color: #0f172a; word-break: break-all;">
              {{ nfcCurrentUid }}
            </div>
            <van-button size="small" type="primary" plain @click="copyNfcUid">複製</van-button>
          </div>
          <div v-if="nfcLengthHint" style="font-size: 11px; color: #64748b; margin-top: 8px; line-height: 1.5;">{{ nfcLengthHint }}</div>
        </div>

        <div style="display: flex; justify-content: space-between; align-items: center; margin-top: 18px;">
          <span style="font-size: 13px; color: #64748b; font-weight: bold;">歷史（最近 {{ NFC_HISTORY_MAX }} 筆）</span>
          <van-button v-if="nfcHistory.length" size="mini" plain type="danger" @click="clearNfcHistory">清除歷史</van-button>
        </div>
        <div v-if="!nfcHistory.length" style="font-size: 12px; color: #94a3b8; margin-top: 8px;">尚無紀錄</div>
        <div v-else style="margin-top: 8px; max-height: 36vh; overflow-y: auto;">
          <div
            v-for="entry in nfcHistory"
            :key="entry.uid + '-' + entry.at"
            style="display: flex; justify-content: space-between; align-items: center; padding: 7px 0; border-bottom: 1px solid #f1f5f9; font-size: 13px;"
          >
            <span style="font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; color: #0f172a;">{{ entry.uid }}</span>
            <span style="color: #64748b; font-size: 12px;">{{ formatPublishTime(entry.at) }}</span>
          </div>
        </div>
      </div>
    </van-popup>

    <!--
      投放到電視（cast-to-tv）：選擇電視。搜尋只找得到同一網路的 Chromecast 電視；
      搜不到時可手動輸入 IP（電視的「設定 → 網路」可查到）。
    -->
    <!--
      投放前的聲音檢查（cast-audio-aac D5）：影片的聲音是杜比（E-AC-3／AC-3）時，電視的投放播放器播不出聲音。
      同一個對話框有三個畫面：詢問、轉換中（進度與取消）、轉換失敗（原因，原檔完好時仍可直接投放）。
    -->
    <van-dialog
      v-model:show="castAudioDialog.show"
      :title="castAudioDialogTitle"
      :show-confirm-button="false"
      style="max-width: 340px; width: 88%;"
    >
      <div style="padding: 10px 20px 18px; display: flex; flex-direction: column; gap: 10px;">
        <div
          v-if="castAudioDialog.title"
          style="font-size: 12px; color: #94a3b8; text-align: center; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;"
        >{{ castAudioDialog.title }}</div>

        <template v-if="castAudioDialog.stage === 'ask'">
          <p style="font-size: 13px; color: #334155; margin: 0 0 4px; line-height: 1.7; white-space: pre-line;">{{ castAudioWarning(castAudioDialog.codecLabel) }}</p>
          <van-button type="primary" block @click="answerCastAudio('convert')">轉換並投放</van-button>
          <van-button block plain @click="answerCastAudio('direct')">直接投放（可能沒有聲音）</van-button>
          <van-button block plain style="border: none; color: #64748b;" @click="answerCastAudio('cancel')">取消</van-button>
        </template>

        <template v-else-if="castAudioDialog.stage === 'converting'">
          <p style="font-size: 13px; color: #334155; margin: 0; text-align: center;">{{ describeConvertProgress(castAudioDialog.progress) }}</p>
          <van-progress :percentage="convertProgressPercent(castAudioDialog.progress)" :show-pivot="false" color="#0f172a" stroke-width="6" />
          <p style="font-size: 12px; color: #94a3b8; margin: 0 0 4px; text-align: center; line-height: 1.6;">只轉聲音，畫面不重新壓縮。完成前請不要關閉 App。</p>
          <!-- 寫回原檔途中不能停：停在一半原檔就不完整了 -->
          <van-button block plain :disabled="castAudioDialog.progress?.phase === 'save'" @click="cancelCastAudioConvert">取消轉換</van-button>
        </template>

        <template v-else>
          <p style="font-size: 13px; color: #334155; margin: 0 0 4px; line-height: 1.7; word-break: break-word;">{{ castAudioDialog.failure }}</p>
          <van-button v-if="castAudioDialog.canCastOriginal" type="primary" block @click="answerCastAudio('direct')">直接投放（可能沒有聲音）</van-button>
          <van-button block plain @click="answerCastAudio('cancel')">關閉</van-button>
        </template>
      </div>
    </van-dialog>

    <van-popup v-model:show="showTvPicker" position="bottom" round closeable :style="{ maxHeight: '85vh' }">
      <div style="padding: 20px 16px 24px;">
        <div style="font-size: 16px; font-weight: bold; color: #0f172a; margin-bottom: 4px;">選擇電視</div>
        <div style="font-size: 12px; color: #64748b; margin-bottom: 12px;">電視需與手機在同一個網路（例如連上手機的熱點）</div>

        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px;">
          <span style="font-size: 13px; color: #64748b; font-weight: bold;">附近的電視</span>
          <van-button size="mini" plain :loading="tvPickerSearching" @click="searchTvs">重新搜尋</van-button>
        </div>
        <div v-if="tvPickerSearching && !tvPickerDevices.length" style="display: flex; align-items: center; gap: 8px; font-size: 13px; color: #64748b; padding: 10px 0;">
          <van-loading size="16px" /> 搜尋中…
        </div>
        <div v-else-if="!tvPickerDevices.length" style="font-size: 13px; color: #94a3b8; padding: 10px 0;">
          沒有找到電視。請確認電視已開機、與手機在同一個網路，或在下方輸入電視的 IP。
        </div>
        <div v-else style="max-height: 40vh; overflow-y: auto;">
          <div
            v-for="device in tvPickerDevices"
            :key="device.udn || device.host"
            @click="chooseTv({ udn: device.udn, name: device.name, host: device.host })"
            style="display: flex; justify-content: space-between; align-items: center; padding: 12px 4px; border-bottom: 1px solid #f1f5f9; cursor: pointer;"
          >
            <div>
              <div style="font-size: 14px; color: #0f172a;">{{ device.name }}</div>
              <div style="font-size: 11px; color: #94a3b8;">{{ device.model ? device.model + ' · ' : '' }}{{ device.host }}</div>
            </div>
            <span v-if="rememberedTv && (rememberedTv.udn ? rememberedTv.udn === device.udn : rememberedTv.host === device.host)" style="font-size: 11px; color: #64748b;">上次使用</span>
          </div>
        </div>

        <div style="font-size: 13px; color: #64748b; font-weight: bold; margin-top: 18px; margin-bottom: 8px;">手動輸入 IP</div>
        <div style="display: flex; gap: 8px; align-items: center;">
          <input
            v-model="tvPickerManualIp"
            inputmode="decimal"
            placeholder="例如 192.168.1.20"
            style="flex: 1; padding: 8px 10px; border: 1px solid #e2e8f0; border-radius: 6px; font-size: 14px;"
            @keyup.enter="chooseManualTv"
          />
          <van-button size="small" type="primary" @click="chooseManualTv">連線</van-button>
        </div>
      </div>
    </van-popup>

    <!-- 投放控制面板：投放進行中時固定在畫面底部，關掉 App 再回來也會取回狀態 -->
    <div v-if="castStatus && castStatus.active" style="height: 178px;" aria-hidden="true"></div>
    <div
      v-if="castStatus && castStatus.active"
      style="position: fixed; left: 8px; right: 8px; bottom: calc(8px + env(safe-area-inset-bottom)); z-index: 1500; background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; box-shadow: 0 4px 16px rgba(15, 23, 42, 0.12); padding: 10px 12px;"
    >
      <div style="font-size: 11px; color: #64748b; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;">
        {{ ACTION_GLYPH.cast }} {{ castStatus.deviceName }} · {{ describePlayerState(castStatus.playerState) }}
      </div>
      <div style="font-size: 13px; color: #0f172a; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; margin-top: 2px;">{{ castStatus.title }}</div>

      <!-- 進度：拖曳期間顯示拖到的位置，放開才跳轉；片長未知時停用 -->
      <div style="display: flex; align-items: center; gap: 10px; margin-top: 10px;">
        <span style="font-size: 11px; color: #64748b; font-variant-numeric: tabular-nums; min-width: 36px;">{{ formatCastTime(castSliderPosition) }}</span>
        <div style="flex: 1;">
          <van-slider
            :model-value="castSliderPosition"
            :min="0"
            :max="castSliderMax"
            :step="1"
            :disabled="!castSeekable"
            bar-height="3px"
            button-size="14px"
            active-color="#64748b"
            inactive-color="#e2e8f0"
            @update:model-value="onCastSliderInput"
            @change="onCastSliderChange"
          />
        </div>
        <span style="font-size: 11px; color: #64748b; font-variant-numeric: tabular-nums; min-width: 36px; text-align: right;">{{ formatCastTime(castStatus.duration) }}</span>
      </div>

      <!-- 音量：調的是電視播放器的音量（與遙控器相同）；電視尚未回報音量時停用 -->
      <div style="display: flex; align-items: center; gap: 10px; margin-top: 8px;">
        <span style="font-size: 11px; color: #64748b; min-width: 36px;">音量</span>
        <div style="flex: 1;" :style="{ opacity: castStatus.muted ? 0.45 : 1 }">
          <van-slider
            :model-value="castVolumePercent"
            :min="0"
            :max="100"
            :step="5"
            :disabled="!castVolumeKnown"
            bar-height="3px"
            button-size="14px"
            active-color="#64748b"
            inactive-color="#e2e8f0"
            @update:model-value="onCastVolumeInput"
            @change="onCastVolumeChange"
          />
        </div>
        <span style="font-size: 11px; color: #64748b; font-variant-numeric: tabular-nums; min-width: 36px; text-align: right;">{{ !castVolumeKnown ? '--' : castStatus.muted ? '靜音' : castVolumePercent + '%' }}</span>
      </div>

      <div style="display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 10px;">
        <div style="display: flex; gap: 6px;">
          <van-button size="mini" :style="GLYPH_BUTTON_STYLE" :title="`倒退 ${CAST_REWIND_SECONDS} 秒`" @click="seekCastBy(-CAST_REWIND_SECONDS)">{{ ACTION_GLYPH.rewind }}</van-button>
          <van-button size="mini" :style="GLYPH_BUTTON_STYLE" :title="castStatus.playerState === 'PAUSED' ? '繼續' : '暫停'" @click="toggleCastPause">{{ castStatus.playerState === 'PAUSED' ? ACTION_GLYPH.play : ACTION_GLYPH.pause }}</van-button>
          <van-button size="mini" :style="GLYPH_BUTTON_STYLE" :title="`前進 ${CAST_FORWARD_SECONDS} 秒`" @click="seekCastBy(CAST_FORWARD_SECONDS)">{{ ACTION_GLYPH.forward }}</van-button>
          <van-button size="mini" :style="GLYPH_BUTTON_STYLE" title="停止投放" @click="stopTvCast">{{ ACTION_GLYPH.stop }}</van-button>
        </div>
        <div style="display: flex; gap: 6px;">
          <van-button size="mini" plain :disabled="castStatus.playerState === 'LOADING'" @click="toggleCastAudioOnly">{{ audioOnlyToggleLabel(castStatus.audioOnly) }}</van-button>
          <van-button size="mini" plain :disabled="!castVolumeKnown" @click="toggleCastMute">{{ castStatus.muted ? '取消靜音' : '靜音' }}</van-button>
          <van-button size="mini" plain @click="changeCastTv">換電視</van-button>
        </div>
      </div>
    </div>

    <van-dialog
      v-model:show="showParsingModal"
      :show-confirm-button="false"
      show-cancel-button
      cancel-button-text="取消"
      :close-on-click-overlay="false"
      @cancel="onParsingCancel"
      style="max-width: 360px; width: 82%;"
    >
      <div style="padding: 26px 20px 18px; display: flex; flex-direction: column; align-items: center; gap: 12px;">
        <van-loading size="26px" />
        <span style="font-size: 14px; color: #0f172a; text-align: center;">{{ parsingMessage }}</span>
      </div>
    </van-dialog>

    <van-dialog
      v-model:show="showErrorLogModal"
      title=" 錯誤紀錄"
      show-cancel-button
      confirm-button-text="複製全部"
      cancel-button-text="關閉"
      :before-close="onErrorLogClose"
      style="max-width: 560px; width: 94%;"
    >
      <div style="padding: 12px 16px;">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px;">
          <span style="font-size: 12px; color: #64748b;">
            共 {{ errorLog.length }} 筆，最新在最上面
          </span>
          <van-button size="mini" type="danger" plain :disabled="!errorLog.length" @click="clearErrorLog">
            清空
          </van-button>
        </div>

        <div v-if="!errorLog.length" style="padding: 24px 0; text-align: center; color: #94a3b8; font-size: 13px;">
          目前沒有錯誤紀錄
        </div>

        <div v-else style="max-height: 340px; overflow-y: auto; border: 1px solid #e2e8f0; border-radius: 6px;">
          <div
            v-for="(item, idx) in displayedErrorLog"
            :key="item.time + '_' + idx"
            style="padding: 8px 10px; border-bottom: 1px solid #e2e8f0;"
          >
            <div style="font-size: 11px; color: #64748b; margin-bottom: 3px;">
              {{ formatPublishTime(item.time) }} · {{ item.context }}
            </div>
            <div style="font-size: 12px; color: #0f172a; word-break: break-all; line-height: 1.5; white-space: pre-wrap;">
              {{ item.message }}
            </div>
          </div>
        </div>

        <p style="font-size: 11px; color: #94a3b8; margin: 10px 0 0 0; line-height: 1.5;">
          紀錄僅存於本機、不會自動上傳。複製前請確認內容不含你不願外流的資訊（例如帶權杖的網址）。
        </p>
      </div>
    </van-dialog>

    <!--  應用程式更新彈窗 -->
    <van-dialog
      v-model:show="showUpdateModal"
      :title="` 發現新版本 v${updateInfo.latestVersion}`"
      :show-confirm-button="!isUpdating"
      :show-cancel-button="!isUpdating"
      :confirm-button-text="updateFailed ? '重試下載' : '立即更新'"
      cancel-button-text="稍後再說"
      :close-on-click-overlay="false"
      :before-close="handleBeforeCloseUpdateModal"
    >
      <div style="padding: 16px; max-height: 380px; overflow-y: auto;">
        <div style="font-size: 13px; color: #64748b; margin-bottom: 8px; display: flex; justify-content: space-between;">
          <span>目前版本: <b>v{{ version }}</b></span>
          <span style="color: #64748b; font-weight: bold;">最新: v{{ updateInfo.latestVersion }}</span>
        </div>

        <div v-if="!isUpdating && !updateFailed" style="background: #f8fafc; border-radius: 8px; padding: 12px; margin-bottom: 8px; border: 1px solid #e2e8f0;">
          <div style="font-size: 12px; font-weight: bold; color: #0f172a; margin-bottom: 4px;">更新說明:</div>
          <div style="font-size: 12px; color: #64748b; white-space: pre-wrap; line-height: 1.5;">{{ updateInfo.releaseNotes }}</div>
        </div>

        <!-- 下載進度條 -->
        <div v-if="isUpdating" style="padding: 16px 0; text-align: center;">
          <div style="font-size: 14px; color: #0f172a; margin-bottom: 12px; font-weight: 600;">
            {{ updateStatusText || `正在下載更新檔 (${updateProgress.percent}%)...` }}
          </div>
          <van-progress :percentage="updateProgress.percent" stroke-width="10" color="#64748b" />
          <div v-if="updateProgress.totalBytes > 0" style="font-size: 12px; color: #64748b; text-align: right; margin-top: 8px;">
            {{ formatBytes(updateProgress.downloadedBytes) }} / {{ formatBytes(updateProgress.totalBytes) }}
          </div>
          <div v-if="updateProgress.percent >= 100 && !updateInstallLaunched" style="font-size: 12px; color: #64748b; margin-top: 10px; font-weight: 500;">
             下載完成，正在啟動安裝程序...
          </div>
          <div v-if="updateInstallLaunched" style="margin-top: 12px; text-align: left;">
            <div style="font-size: 12px; color: #64748b; line-height: 1.6;">
              Android 12 以上會直接裝好，AVD 自動關閉，之後從通知或桌面重新開啟；較舊的系統請在安裝畫面按「安裝」。
              若都沒有動靜，請按「重新開啟安裝」；仍然不行可改用瀏覽器下載。
            </div>
            <div style="display: flex; gap: 8px; margin-top: 10px;">
              <van-button size="small" type="primary" block @click="reopenApkInstaller">重新開啟安裝</van-button>
              <van-button size="small" type="default" block @click="openBrowserRelease">瀏覽器下載</van-button>
            </div>
            <van-button size="small" type="default" block plain style="margin-top: 8px;" @click="closeUpdateModalAfterInstall">關閉</van-button>
          </div>
        </div>

        <!-- 錯誤狀態 -->
        <div v-if="updateFailed" style="padding: 12px; background: #f8fafc; border-radius: 8px; border: 1px solid #e2e8f0; margin-top: 8px;">
          <div style="font-size: 12px; color: #0f172a; font-weight: 500;">下載失敗: {{ updateErrorMsg }}</div>
          <div style="display: flex; gap: 8px; margin-top: 10px;">
            <van-button size="small" type="primary" block @click="startDownloadAndInstall">
              重試下載
            </van-button>
            <van-button size="small" type="default" block @click="openBrowserRelease">
              瀏覽器下載
            </van-button>
          </div>
        </div>
      </div>
    </van-dialog>

    <!-- 頻道自動追蹤管理彈窗 -->
    <van-dialog v-model:show="showChannelModal" title="頻道自動追蹤排程" confirm-button-text="關閉" :show-cancel-button="false">
      <div style="padding: 16px; max-height: 70vh; overflow-y: auto;">
        <!--
          追蹤停擺的持續狀態指示。移除備援後 API 不可用即等於追蹤完全停止，
          一則飄過的 Toast 不足以讓使用者察覺 —— 錯過那一則可能數日後才發現
          完全沒有新片。此處常駐於彈窗頂部，恢復後自動消失。

          停擺是需要使用者注意的狀態，但不是不可逆的操作，故以左側粗邊線
          與文字層級表達，不動用唯一的強調色。
        -->
        <div
          v-if="trackingNotice"
          :style="`border-left: 3px solid ${UI_COLOR.text}; padding: 2px 0 2px 10px; margin-bottom: 14px;`"
        >
          <div :style="`font-size: 12.5px; font-weight: 600; color: ${UI_COLOR.text}; margin-bottom: 3px;`">
            {{ trackingNotice.title }}
          </div>
          <div :style="`font-size: 11px; color: ${UI_COLOR.textMuted}; line-height: 1.6;`">
            {{ trackingNotice.detail }}
          </div>
        </div>

        <!--
          頻道數增加使既有間隔低於新下限：規格要求 MUST 於頻道管理介面告知，
          MUST NOT 在使用者未察覺的情況下持續以會耗盡配額的頻率檢查。
        -->
        <div
          v-if="intervalBelowFloor"
          :style="`border-left: 3px solid ${UI_COLOR.textMuted}; padding: 2px 0 2px 10px; margin-bottom: 14px;`"
        >
          <div :style="`font-size: 12.5px; font-weight: 600; color: ${UI_COLOR.text}; margin-bottom: 3px;`">
            檢查間隔已低於安全下限
          </div>
          <div :style="`font-size: 11px; color: ${UI_COLOR.textMuted}; line-height: 1.6;`">
            目前設定 {{ monitorConfig.checkIntervalMinutes }} 分鐘。{{ intervalFloorReason }}
            請於下方調整，否則每日配額可能提前耗盡而使追蹤停止。
          </div>
        </div>

        <!-- 頂部控制面板。拆掉容器，改以留白與分隔線分組 -->
        <div style="margin-bottom: 18px;">
          <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 4px;">
            <span :style="`font-size: 13px; font-weight: 600; color: ${UI_COLOR.text};`">定時自動檢查新片</span>
            <van-switch v-model="monitorConfig.autoCheckEnabled" size="20px" />
          </div>
          <div :style="`font-size: 11px; color: ${UI_COLOR.textFaint}; margin-bottom: 14px;`">
            上次檢查 {{ monitorConfig.lastGlobalCheckTime ? new Date(monitorConfig.lastGlobalCheckTime).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : '尚未檢查' }}
          </div>

          <!-- 檢查間隔。下限依頻道數與每日配額推導，低於下限一律拒絕 -->
          <div style="margin-bottom: 14px;">
            <div style="display: flex; justify-content: space-between; align-items: center; gap: 8px;">
              <div :style="`font-size: 12px; color: ${UI_COLOR.text}; flex-shrink: 0;`">檢查間隔（分鐘）</div>
              <div style="display: flex; align-items: center; gap: 4px;">
                <van-field
                  v-model="checkIntervalDraft"
                  type="digit"
                  :placeholder="String(intervalFloorMinutes)"
                  :style="`background: ${UI_COLOR.surfaceMuted}; font-size: 12px; padding: 4px 8px; width: 68px;`"
                />
                <van-button size="mini" :style="`${GLYPH_BUTTON_STYLE} min-width: 44px; font-size: 12px;`" @click="applyCheckInterval">
                  套用
                </van-button>
              </div>
            </div>
          </div>

          <!-- 啟動時是否補做檢查。預設開啟，維持既有行為 -->
          <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 14px;">
            <div style="flex: 1; min-width: 0; margin-right: 8px;">
              <div :style="`font-size: 12px; color: ${UI_COLOR.text};`">啟動時檢查</div>
            </div>
            <van-switch v-model="checkOnStartupEnabled" size="18px" />
          </div>

          <!-- YouTube Data API 金鑰：頻道追蹤的必要條件，未設定即停止追蹤 -->
          <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 14px;">
            <div style="flex: 1; min-width: 0; margin-right: 8px;">
              <div :style="`font-size: 12px; color: ${UI_COLOR.text};`">
                YouTube Data API 金鑰
                <span :style="`font-size: 10px; margin-left: 6px; color: ${UI_COLOR.textFaint};`">{{ youtubeApiKey.trim() ? '已設定' : '未設定' }}</span>
              </div>
            </div>
            <van-button size="mini" :style="`${GLYPH_BUTTON_STYLE} min-width: 44px; font-size: 12px;`" @click="openApiKeyEditor">
              設定
            </van-button>
          </div>

          <div style="display: flex; gap: 16px;">
            <van-button
              :loading="isCheckingChannels"
              :style="`${GLYPH_BUTTON_STYLE} min-width: 0; padding: 0; font-size: 12.5px; color: ${UI_COLOR.text}; font-weight: 600;`"
              @click="checkAllMonitoredChannels(true)"
            >立即檢查</van-button>
            <van-button
              :style="`${GLYPH_BUTTON_STYLE} min-width: 0; padding: 0; font-size: 12.5px;`"
              @click="simulateGlobalNewVideo"
            >模擬測試</van-button>
          </div>

          <!--
            逐頻道進度。放在按鈕正下方 —— 那是使用者按下去之後注視的位置。
            卡住時會停在該頻道的名稱上，使「是哪個頻道慢」可被指認。
          -->
          <div
            v-if="checkProgressText"
            :style="`margin-top: 8px; font-size: 11px; color: ${UI_COLOR.textMuted}; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;`"
          >
            {{ checkProgressText }}
          </div>
        </div>

        <!-- 頻道備份與回復 -->
        <div :style="`border-top: 1px solid ${UI_COLOR.line}; padding-top: 14px; margin-bottom: 18px;`">
          <div :style="`font-size: 12px; font-weight: 600; color: ${UI_COLOR.text}; margin-bottom: 8px;`">頻道備份與回復</div>
          <div style="display: flex; gap: 16px;">
            <van-button
              :style="`${GLYPH_BUTTON_STYLE} min-width: 0; padding: 0; font-size: 12px;`"
              @click="exportChannelsJson"
            >備份</van-button>
            <van-button
              :style="`${GLYPH_BUTTON_STYLE} min-width: 0; padding: 0; font-size: 12px;`"
              @click="triggerImportChannels"
            >匯入</van-button>
          </div>
          <!-- 隱藏的本地 JSON 檔案選取 input -->
          <input ref="channelFileInputRef" type="file" accept=".json" style="display: none;" @change="handleChannelFileChange" />
        </div>

        <!-- 手動加入頻道輸入框 -->
        <div style="display: flex; gap: 8px; margin-bottom: 18px; align-items: center;">
          <van-field
            v-model="manualChannelInput"
            placeholder="貼上 YouTube 頻道網址或 @handle"
            clearable
            :style="`background: ${UI_COLOR.surfaceMuted}; font-size: 12px; padding: 8px 12px;`"
          />
          <van-button
            :loading="isAddingManualChannel"
            :style="`${GLYPH_BUTTON_STYLE} min-width: 44px; font-size: 12.5px; color: ${UI_COLOR.text}; font-weight: 600; flex-shrink: 0;`"
            @click="addManualChannel"
          >加入</van-button>
        </div>

        <!-- 已追蹤頻道清單 -->
        <div :style="`font-size: 12px; font-weight: 600; color: ${UI_COLOR.textMuted}; margin-bottom: 4px; display: flex; justify-content: space-between; border-top: 1px solid ${UI_COLOR.line}; padding-top: 14px;`">
          <span>已追蹤頻道（{{ monitoredChannels.length }}）</span>
          <span v-if="monitoredChannels.length > 0" :style="`color: ${UI_COLOR.textMuted}; cursor: pointer;`" @click="clearAllChannels">清空</span>
        </div>

        <div v-if="monitoredChannels.length === 0" :style="`text-align: center; color: ${UI_COLOR.textFaint}; padding: 24px 0; font-size: 12px;`">
          尚未新增追蹤頻道。<br>請在上方輸入框貼上 YouTube 頻道網址或 @handle 加入追蹤。
        </div>

        <div v-else>
          <!--
            三行卡片。拆掉盒中盒：不再有卡片容器與其內的灰底盒，
            改以髮絲分隔線與留白分組。第二行因此拿回整行寬度給影片標題。
          -->
          <div
            v-for="(channel, channelIndex) in monitoredChannels"
            :key="channel.channelId"
            :style="`padding: 12px 0; ${channelIndex > 0 ? `border-top: 1px solid ${UI_COLOR.line};` : ''}`"
          >
            <!-- 第一行：頭像、名稱、啟用開關、取消追蹤 -->
            <div style="display: flex; align-items: center; justify-content: space-between;">
              <div style="display: flex; align-items: center; gap: 10px; overflow: hidden; flex: 1; margin-right: 8px;">
                <!--
                  頻道頭像 —— 全應用程式唯一保留的圖像，因為它承載識別資訊
                  而非裝飾：使用者以頭像在清單中辨認頻道。

                  取不到時呈現中性佔位（灰底圓形加頻道名首字），MUST NOT 以
                  平台通用標誌替代 —— 那會讓「尚未取得」與「這就是該頻道的
                  樣子」變得無法分辨。

                  載入失敗時**清空已儲存的網址**而非替換圖片：YouTube 的頭像
                  網址會過期輪替，替換只是把失效狀態藏起來，清空則使它進入
                  待修復狀態，下次啟動即自動重抓。
                -->
                <img
                  v-if="channel.thumbnail"
                  :src="channel.thumbnail"
                  :style="`width: 32px; height: 32px; border-radius: 50%; object-fit: cover; background: ${UI_COLOR.line}; flex-shrink: 0;`"
                  @error="channel.thumbnail = ''"
                />
                <div
                  v-else
                  :style="`width: 32px; height: 32px; border-radius: 50%; background: ${UI_COLOR.line}; color: ${UI_COLOR.textMuted}; flex-shrink: 0; display: flex; align-items: center; justify-content: center; font-size: 13px; font-weight: 600;`"
                >{{ channelInitial(channel) }}</div>
                <div :style="`font-size: 13px; font-weight: 600; color: ${UI_COLOR.text}; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; flex: 1; min-width: 0;`">
                  {{ channel.title }}
                </div>
              </div>

              <div style="display: flex; align-items: center; gap: 12px; flex-shrink: 0;">
                <van-switch v-model="channel.enabled" size="18px" />
                <!--
                  取消追蹤刻意**不**納入字元按鈕的視覺收斂（見 channel-ui-layout
                  的「取消追蹤按鈕維持既有的視覺辨識度」）：它緊鄰啟用開關且
                  沒有二次確認，而移除頻道會使該頻道的關鍵字設定永久遺失。
                  縮小視覺目標會提高誤觸機率，而誤觸的代價無法復原。
                -->
                <van-button size="mini" type="danger" plain icon="cross" round @click="removeMonitoredChannel(channel.channelId)" style="padding: 0; width: 22px; height: 22px;" />
              </div>
            </div>

            <!--
              第二行：發布時間，獨占一行。

              時間與標題**刻意不併行** —— 時間佔去約二十個字元的固定寬度，
              併行時標題在手機寬度下只剩六至八個字可見。而標題才是使用者
              判斷「這支要不要看」的依據，時間只是輔助。
            -->
            <div :style="`font-size: 11px; color: ${UI_COLOR.textFaint}; margin-top: 6px; padding-left: 42px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;`">
              <template v-if="channel.lastPublishedTime">{{ formatPublishTime(channel.lastPublishedTime) }}</template>
              <template v-else>等待新片比對中</template>
            </div>

            <!-- 第三行：最新影片標題，獨占整行以取得完整寬度 -->
            <div
              v-if="channel.lastVideoTitle"
              :style="`font-size: 12px; color: ${UI_COLOR.text}; margin-top: 2px; padding-left: 42px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;`"
            >{{ channel.lastVideoTitle }}</div>

            <!-- 第四行：關鍵字入口與測試 -->
            <div style="display: flex; align-items: center; gap: 16px; margin-top: 6px; padding-left: 42px;">
              <span
                :style="`font-size: 11px; color: ${UI_COLOR.textMuted}; cursor: pointer; padding: 6px 0;`"
                title="設定此頻道的標題關鍵字篩選"
                @click="openKeywordEditor(channel)"
              >{{ keywordEntryLabel(channel) }}</span>
              <span
                :style="`font-size: 11px; color: ${UI_COLOR.textMuted}; cursor: pointer; padding: 6px 0;`"
                title="模擬此頻道發布新片（插隊下載最新一部影片）"
                @click="simulateNewVideo(channel)"
              >測試</span>
            </div>
          </div>
        </div>
      </div>
    </van-dialog>


    <!-- 頻道標題關鍵字編輯（草稿式：確認才寫回訂閱，取消不影響） -->
    <van-dialog
      v-model:show="showKeywordDialog"
      :title="` ${keywordEditingChannelTitle} 的關鍵字`"
      show-cancel-button
      confirm-button-text="確認"
      cancel-button-text="取消"
      :before-close="onKeywordDialogBeforeClose"
    >
      <div style="padding: 14px 16px; max-height: 60vh; overflow-y: auto;">
        <p style="font-size: 12px; color: #64748b; line-height: 1.6; margin: 0 0 10px;">
          只下載<b>標題含有</b>下列任一關鍵字的新影片。未設定任何關鍵字時，維持追蹤該頻道的全部影片。
        </p>
        <p style="font-size: 11px; color: #94a3b8; line-height: 1.6; margin: 0 0 12px;">
          比對忽略英文大小寫、全形半形與繁簡字形差異。<br>
          逗號（<code>,</code> 或 <code>，</code>）是<b>分隔符</b>，不可作為關鍵字內容；
          每個頻道最多 {{ KEYWORD_MAX_COUNT }} 個關鍵字，單項最長 {{ KEYWORD_MAX_LENGTH }} 字元。
        </p>

        <van-field
          v-model="keywordInput"
          placeholder="輸入關鍵字後按 Enter 或逗號新增"
          clearable
          style="border: 1px solid #e2e8f0; border-radius: 8px; padding: 6px 10px;"
          @keyup.enter="commitKeywordInput"
          @update:model-value="(v: string) => { if (/[,，]/.test(v)) commitKeywordInput(); }"
        />

        <div v-if="keywordRejections.length > 0" style="margin-top: 10px; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 8px 10px;">
          <div v-for="(reason, i) in keywordRejections" :key="i" style="font-size: 11px; color: #0f172a; line-height: 1.6;">
             {{ reason }}
          </div>
        </div>

        <div style="display: flex; align-items: center; justify-content: space-between; margin: 14px 0 6px;">
          <span style="font-size: 12px; font-weight: 600; color: #64748b;">
            已設定 ({{ keywordDraft.length }}/{{ KEYWORD_MAX_COUNT }})
          </span>
          <span
            v-if="keywordDraft.length > 0"
            style="font-size: 12px; color: #64748b; cursor: pointer;"
            @click="clearKeywordDraft"
          >
            全部清空
          </span>
        </div>

        <div v-if="keywordDraft.length === 0" style="font-size: 12px; color: #94a3b8; text-align: center; padding: 14px 0; background: #f8fafc; border-radius: 8px;">
          尚未設定關鍵字 —— 目前追蹤此頻道的全部影片。
        </div>
        <div v-else style="display: flex; flex-wrap: wrap; gap: 6px;">
          <van-tag
            v-for="(kw, i) in keywordDraft"
            :key="kw"
            type="primary"
            plain
            closeable
            size="medium"
            style="font-size: 12px; padding: 4px 8px;"
            @close="removeKeywordAt(i)"
          >
            {{ kw }}
          </van-tag>
        </div>
      </div>
    </van-dialog>

    <!-- YouTube Data API 金鑰編輯（草稿式：確認才寫回，取消不影響） -->
    <van-dialog
      v-model:show="showApiKeyDialog"
      title=" YouTube Data API 金鑰"
      show-cancel-button
      confirm-button-text="儲存"
      cancel-button-text="取消"
      :before-close="onApiKeyDialogBeforeClose"
    >
      <div style="padding: 14px 16px; max-height: 60vh; overflow-y: auto;">
        <p style="font-size: 12px; color: #64748b; line-height: 1.6; margin: 0 0 10px;">
          頻道追蹤只有 <b>YouTube Data API</b> 一條通道 —— 未設定有效金鑰時追蹤即停止運作。API 提供結構化的發布時間與直播狀態、每輪 50 筆候選視窗，以及官方服務水準。
        </p>
        <p style="font-size: 11px; color: #94a3b8; line-height: 1.7; margin: 0 0 12px;">
          <b>免費，不需信用卡</b>：每個 Google Cloud 專案每日 10,000 單位額度，本應用程式的用量約 5%。<br>
          需自行於 Google Cloud Console 建立專案、啟用「YouTube Data API v3」並產生 API 金鑰。<br>
          金鑰只存在本機，<b>不會</b>寫入頻道備份，也不會出現在錯誤日誌中。<br>
          留空即停止頻道追蹤；影片下載、播放清單解析與頻道網址解析不受影響。
        </p>

        <van-field
          v-model="apiKeyDraft"
          :type="apiKeyVisible ? 'text' : 'password'"
          placeholder="貼上 API 金鑰（AIza...）"
          clearable
          style="border: 1px solid #e2e8f0; border-radius: 8px; padding: 6px 10px;"
        />

        <div style="display: flex; align-items: center; justify-content: space-between; margin-top: 10px;">
          <span
            style="font-size: 11px; color: #64748b; cursor: pointer;"
            @click="apiKeyVisible = !apiKeyVisible"
          >
            {{ apiKeyVisible ? ' 隱藏金鑰' : ' 顯示金鑰' }}
          </span>
          <span
            v-if="apiKeyDraft.trim()"
            style="font-size: 11px; color: #64748b; cursor: pointer;"
            @click="apiKeyDraft = ''"
          >
            清除
          </span>
        </div>

        <div v-if="youtubeApiKey.trim()" style="margin-top: 12px; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 8px 10px;">
          <div style="display: flex; justify-content: space-between; align-items: baseline; font-size: 11px; color: #64748b;">
            <span>今日用量（估算）</span>
            <span style="font-variant-numeric: tabular-nums;">
              <b>{{ apiUnitsUsedToday }}</b> / {{ DAILY_QUOTA_UNITS }}
            </span>
          </div>
          <div style="font-size: 10px; color: #94a3b8; line-height: 1.6; margin-top: 4px;">
            由本機自行累計，非官方數字。同一把金鑰用於多台裝置、或同一專案被其他工具使用時，實際用量會高於此值。
            權威數字請見 Google Cloud Console 的「配額和系統限制」。<br>
            每天 <b>{{ apiQuotaResetLocalTime }}</b> 歸零（Google 以太平洋時間午夜重置，此處已換算為當地時間）。
          </div>
        </div>

        <div v-if="monitorConfig.apiQuotaSuppressedUntil && Date.now() < monitorConfig.apiQuotaSuppressedUntil"
             style="margin-top: 12px; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 8px 10px; font-size: 11px; color: #0f172a; line-height: 1.6;">
           今日配額已用盡，頻道追蹤暫停中。配額於太平洋時間午夜重置後會自動恢復，不需手動處理。
        </div>
        <div v-else-if="monitorConfig.apiRejectedKeyFingerprint"
             style="margin-top: 12px; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 8px 10px; font-size: 11px; color: #0f172a; line-height: 1.6;">
           目前的金鑰被 API 拒絕（無效、已撤銷，或該專案未啟用 YouTube Data API v3）。請確認後更換金鑰。
        </div>
      </div>
    </van-dialog>

    <YouTubeBatchModal
      v-model:show="showPlaylistModal"
      :channel-title="parsedChannelTitle"
      :playlist-title="parsedPlaylistTitle"
      :items="parsedPlaylistItems"
      :show-lang-filter="parsedSourceIsSearch"
      @confirm="onBatchModalConfirm"
      @cancel="onBatchModalCancel"
    />
    <!--
      選擇文字轉語音的聲音：每一列可直接試聽（▸ 念一句範例，媒體音量），點列名選定。
      第一項為引擎預設。用對話框而非 action sheet，因為每列要有自己的試聽鍵。
    -->
    <van-dialog
      v-model:show="showRadioVoicePicker"
      title="選擇聲音"
      confirm-button-text="關閉"
      :close-on-click-overlay="true"
      style="max-width: 360px; width: 88%;"
      @closed="onRadioVoicePickerClosed"
    >
      <div style="padding: 8px 12px 4px;">
        <div v-if="radioVoiceError" style="font-size: 12px; color: #64748b; padding: 4px 4px 8px;">{{ radioVoiceError }}</div>
        <div class="radio-voice-list">
          <div
            v-for="option in radioVoiceActions"
            :key="option.voice"
            class="radio-voice-row"
            :class="{ 'radio-voice-row--on': option.voice === radioAlarm.ttsVoice }"
            @click="onRadioVoicePick(option)"
          >
            <span style="flex: 1; min-width: 0; font-size: 14px; color: #0f172a; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;">
              {{ option.voice === radioAlarm.ttsVoice ? '● ' : '' }}{{ option.name }}
            </span>
            <van-button
              size="mini"
              :title="radioPreviewingVoice === option.voice ? '停止試聽' : '試聽'"
              :style="GLYPH_BUTTON_STYLE"
              @click.stop="onRadioVoicePreview(option.voice)"
            >{{ radioPreviewingVoice === option.voice ? ACTION_GLYPH.stop : ACTION_GLYPH.play }}</van-button>
          </div>
        </div>
        <p style="font-size: 11px; color: #94a3b8; margin: 8px 0 4px;">按 ▸ 用目前語速念一句範例；點名稱選定。</p>
      </div>
    </van-dialog>

    <!-- 以名稱搜尋股票命中多筆時挑一筆 -->
    <van-action-sheet
      v-model:show="showRadioStockPicker"
      :actions="radioStockPickerActions"
      cancel-text="取消"
      title="找到多筆，請選一支"
      close-on-click-action
      @select="onRadioStockPick"
      style="max-width: 400px; margin: 0 auto; left: 0; right: 0;"
    />

    <van-action-sheet
      v-model:show="showRestoreSheet"
      :actions="restoreActions"
      cancel-text="取消"
      :title="`還原頻道清單 (${restoreSourceName})`"
      :description="`偵測到備份中共有 ${restoreIncomingChannels.length} 個頻道。\n請選擇還原模式：`"
      close-on-click-action
      @select="onRestoreActionSelect"
      style="max-width: 400px; margin: 0 auto; left: 0; right: 0;"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, watch, onUnmounted, onMounted, computed, nextTick } from 'vue';
import { showToast, showLoadingToast, closeToast, showDialog, showConfirmDialog } from 'vant';
import QrcodeVue from 'qrcode.vue';
import YouTubeBatchModal from './components/YouTubeBatchModal.vue';
import RadioMediaPicker from './components/RadioMediaPicker.vue';
import pkg from '../package.json';

const version = pkg.version;

import { App } from '@capacitor/app';
import { Share } from '@capacitor/share';
import { Filesystem, Directory, Encoding } from '@capacitor/filesystem';
import { open as openShell } from '@tauri-apps/plugin-shell';
import { save } from '@tauri-apps/plugin-dialog';
import { writeTextFile } from '@tauri-apps/plugin-fs';
import { DownloadService, isTauri, formatPublishTime, type PlaylistItem } from './services/DownloadService';
import {
  parseProgressKey, advanceParseProgress, collectSourceProgress, pendingSequences,
  applySequenceResults, resetSourceProgress, describeNextBatch, describeProgress,
  SINGLE_SEQUENCE, PARSE_TIMEOUT_MS, PARSE_CANCELLED, PARSE_BATCH_SIZE, type ParseProgress
} from './services/parseScope';
import { buildTaskDisplayTitle } from './services/displayFormat';
import {
  NFC_HISTORY_MAX, appendNfcHistory, sanitizeNfcHistory, describeUidLength,
  getNfcStatus, startNfcScan, stopNfcScan, openNfcSettings as openNfcSystemSettings, onNfcTag, onNfcState,
  type NfcHistoryEntry, type NfcStatus,
} from './services/nfcReader';
import { Capacitor, type PluginListenerHandle } from '@capacitor/core';
import {
  TV_DISCOVER_TIMEOUT_MS, CAST_REWIND_SECONDS, CAST_FORWARD_SECONDS,
  discoverTvs, castToTv, pauseCast, resumeCast, seekCast, stopCast, getCastState, onCastStatus,
  setCastVolume, setCastMuted, volumeToPercent, percentToVolume, setCastAudioOnly, audioOnlyToggleLabel,
  findRememberedTv, sanitizeRememberedTv, formatCastTime, clampSeekTarget, describePlayerState, shouldRediscover, castErrorOf, isValidIpv4,
  probeCastAudio, convertCastAudio, cancelCastConvert, onCastConvertProgress,
  castAudioWarning, describeConvertProgress, convertProgressPercent, canCastOriginalAfter,
  type TvDevice, type RememberedTv, type CastStatus, type CastConvertProgress,
} from './services/tvCast';
import {
  appendErrorEntry, formatErrorLog, sortedForDisplay, decideJournalTransition, type ErrorEntry,
} from './composables/useErrorLog';
import { useNetworkStatus, describeNetworkStatus } from './composables/useNetworkStatus';
import { isDeviceOfflineError, describeEarlyStop, shouldBackoff, describeRateLimit } from './services/rateLimit';
import {
  UI_COLOR, GLYPH_BUTTON_STYLE, GLYPH_BUTTON_DANGER_STYLE, ACTION_GLYPH,
} from './services/visualLanguage';
import { resolveSourceProfile, buildYouTubeSearchUrl } from './services/sourceProfiles';
import { mergeEnriched, type EnrichedItem } from './services/enrichment';
import { matchPermanentError, BOT_CHECK_USER_MESSAGE } from './services/downloadErrors';
import {
  RadioAlarmService,
  describeAlarmSummary,
  describeChannelSummary,
  describePlaybackState,
  describeSelfTest,
  describeStock,
  defaultFileChannelName,
  moveFile,
  canRemoveFile,
  hasWeekday,
  isFileChannel,
  isStockChannel,
  normalizeStockSymbol,
  clampPauseSeconds,
  clampSpeechRate,
  describeTtsVoice,
  DEFAULT_STOCK_CHANNEL_NAME,
  DEFAULT_STOCK_PAUSE_SECONDS,
  lastFailureText,
  newAlarm,
  permissionWarnings,
  registrationWarning,
  toggleWeekday,
  validateTime,
  clampDuration,
  clampVolume,
  type RadioAlarm,
  type RadioAlarmConfig,
  type RadioAlarmStatus,
  type RadioChannel,
  type RadioPickedFiles,
  type RadioStockItem,
  type TtsVoice,
  homeRadioButtons,
} from './services/radioAlarm';
import {
  CarBluetoothService,
  sortBondedDevices,
  describeBondedKind,
  describeCarBluetoothStatus,
  describeCarAutoTap,
  needsSettingsFallback,
  newCarScheduleEntry,
  sortCarSchedule,
  describeCarScheduleStatus,
  validateCarWindow,
  MAX_CAR_SCHEDULE_ENTRIES,
  type BondedDevice,
  type CarBluetoothState,
  type CarScheduleEntry,
  type CarScheduleState,
} from './services/carBluetooth';
import {
  describeAutoUpdate,
  getAutoUpdateSettings,
  setAutoUpdate,
  shouldCheckOnResume,
  shouldPromptVersion,
  type AutoUpdateSettings,
} from './services/appUpdate';
import {
  describeChannelEnd,
  describeTaskEnd,
  describeTvLine,
  getWatchNotifySettings,
  postWatchNotify,
  setWatchNotifySettings,
  testWatchNotify,
  type WatchCategory,
  type WatchNotifySettings,
} from './services/watchNotify';
import {
  nextQuotaResetTime,
  apiKeyFingerprint,
  channelTrackingStatus,
  trackingUnavailableStatusOf,
  describeTrackingStatus,
  describeMissingKeyCheck,
  describeApiFetchFailure,
  describeCheckProgress,
  needsIdentityRepair,
  isGenericChannelThumbnail,
  type ChannelCheckProgress,
  describeApiQuotaExhausted,
  describeApiKeyRejected,
  checkIntervalFloorMinutes,
  describeCheckIntervalFloor,
  addApiUnits,
  currentApiUnitsUsed,
  DAILY_QUOTA_UNITS,
  type ApiErrorKind,
  type ChannelTrackingStatus,
} from './services/youtubeDataApi';
import {
  channelBaseline,
  isFirstTimeTracking,
  selectNewVideos,
  nextChannelBaseline,
  buildChannelVideoTask,
  normalizeChannelKeywords,
  channelKeywords,
  partitionByKeywords,
  describeKeywordFilteredRound,
  describeKeywordFilteredSuffix,
  describeChannelKeywordMiss,
  conservativeAnchor,
  KEYWORD_MAX_COUNT,
  KEYWORD_MAX_LENGTH,
  type ChannelAnchor
} from './composables/useChannelMatching';
import { UpdateService, LATEST_RELEASE_URL, type LatestApk, type UpdateInfo, type DownloadProgress } from './services/UpdateService';
import { createStorage } from './composables/useStorage';
import { useScreenRecorder } from './composables/useScreenRecorder';
import { useAndroidScreenRecord } from './composables/useAndroidScreenRecord';
import { openLiveCamera, liveCameraClosedMessage } from './services/liveCamera';
import {
  IDLE_MIRROR_STATUS, describeMirrorStatus, getScreenMirrorStatus, onScreenMirrorStatus,
  startScreenMirror, stopScreenMirror, type MirrorStatus,
  MUTE_PHONE_KEY, parseMutePhonePref, serializeMutePhonePref, setScreenMirrorMutePhone,
  DIM_PHONE_KEY, parseDimPhonePref, setScreenMirrorDimPhone,
} from './services/screenMirror';
import {
  RECORD_MAX_MINUTES_LIMIT,
  RECORD_DELAY_SECONDS_LIMIT,
  sanitizeMaxMinutes,
  sanitizeDelaySeconds,
  describeRecordingItem,
  recordingCastTarget,
  type RecordingItem,
} from './services/screenRecordAndroid';
import { LocalStorageAdapter, TauriStoreAdapter, localStorageLegacyFallback } from './composables/storageAdapters';
import {
  createTaskStore,
  projectTasks,
  isPlaylistCompleted,
  getPlaylistCompletedCount,
  getPlaylistProgress,
  getChannelCompletedCount,
  type DownloadTask,
  type PlaylistGroupTask,
  type ChannelGroupTask,
} from './composables/useTaskStore';

// 單一權威來源：Windows 使用 Tauri Store，Android / Web 使用 localStorage。
// 舊版雙寫時期遺留於 localStorage 的資料，僅在權威來源無值時作為一次性遷移來源讀取。
const storage = createStorage(
  isTauri() ? new TauriStoreAdapter('config.json') : new LocalStorageAdapter(),
  localStorageLegacyFallback
);
const taskStore = createTaskStore(storage);
const { tasks } = taskStore;

// ===== 自動更新狀態與邏輯 =====
const showUpdateModal = ref(false);
const updateInfo = ref<UpdateInfo>({
  hasUpdate: false,
  latestVersion: version,
  currentVersion: version,
  releaseTitle: '',
  releaseNotes: '',
  downloadUrl: '',
  assetName: '',
  htmlUrl: ''
});
const isUpdating = ref(false);
const updateFailed = ref(false);
/**
 * Android 已叫起系統安裝程式。安裝畫面可能被系統壓在後面（小米 HyperOS），
 * 此時對話框改為提供「重新開啟安裝／瀏覽器下載／關閉」，不能停在沒有按鈕的狀態（update-install-fallback）。
 */
const updateInstallLaunched = ref(false);
/** 已下載的 APK 路徑，供「重新開啟安裝」不必重新下載 */
const downloadedApkPath = ref('');
const updateErrorMsg = ref('');
const updateProgress = ref<DownloadProgress>({
  percent: 0,
  downloadedBytes: 0,
  totalBytes: 0
});

const updateStatusText = ref('');

// 攔截更新彈窗關閉動作 (防止點擊立即更新時彈窗自動關閉)
const handleBeforeCloseUpdateModal = (action: string) => {
  if (action === 'confirm') {
    startDownloadAndInstall();
    return false; // 關鍵：阻止 Vant Dialog 自動關閉！
  } else if (action === 'cancel') {
    if (isUpdating.value && !updateFailed.value) {
      return false; // 下載進行中禁止關閉
    }
    // 這次開啟期間不再為同一版自動跳出（app-auto-update D3）；手動檢查不受影響
    dismissedUpdateVersion.value = updateInfo.value.latestVersion;
    return true; // 允許關閉
  }
  return true;
};

// 手動檢查更新 (設定面板)
const handleManualCheckUpdate = async () => {
  showLoadingToast({
    message: '正在檢查新版本...',
    forbidClick: true,
    duration: 0
  });

  try {
    const res = await UpdateService.checkForUpdates(version, 8000);
    closeToast();
    if (res.hasUpdate) {
      updateInfo.value = res;
      updateFailed.value = false;
      isUpdating.value = false;
      updateStatusText.value = '';
      showUpdateModal.value = true;
    } else {
      showToast({
        message: `目前已是最新版本 (v${version})`,
        icon: 'success'
      });
    }
  } catch (e: any) {
    closeToast();
    reportError('檢查更新', e);
  }
};

// 版本更新的兩個開關（設定面板「版本與更新」）：
// 啟動時檢查更新（預設開，維持原本行為）；發現新版時直接開始下載安裝（預設關，要自動就打開）
const updateCheckOnStartup = storage.defineSetting('avd_update_check_on_startup', true);
const updateAutoInstall = storage.defineSetting('avd_update_auto_install', false);

// 啟動時靜默檢查更新 (背景執行，不打擾)
/** 本次開啟期間按過「稍後再說」的版本（app-auto-update D3）。 */
const dismissedUpdateVersion = ref('');
let lastUpdateCheckAt = 0;

const checkUpdateOnStartup = async () => {
  if (!updateCheckOnStartup.value) return;
  lastUpdateCheckAt = Date.now();
  try {
    const res = await UpdateService.checkForUpdates(version, 5000);
    if (res.hasUpdate && shouldPromptVersion(res.latestVersion, dismissedUpdateVersion.value)
        && !showUpdateModal.value && !isUpdating.value) {
      updateInfo.value = res;
      updateFailed.value = false;
      isUpdating.value = false;
      updateStatusText.value = '';
      showUpdateModal.value = true;
      if (updateAutoInstall.value) void startDownloadAndInstall();
    }
  } catch (e) {
    // 靜默忽略離線或超時
  }
};

// 開始下載與安裝
const startDownloadAndInstall = async () => {
  if (isUpdating.value) return;
  isUpdating.value = true;
  updateFailed.value = false;
  updateInstallLaunched.value = false;
  updateErrorMsg.value = '';
  updateStatusText.value = '正在連接伺服器...';
  updateProgress.value = {
    percent: 0,
    downloadedBytes: 0,
    totalBytes: 0
  };

  const MAX_RETRIES = 3;
  let attempt = 0;

  while (attempt <= MAX_RETRIES) {
    if (attempt > 0) {
      updateStatusText.value = `下載失敗，正在進行第 ${attempt} 次重試 (共 ${MAX_RETRIES} 次)...`;
      await new Promise(r => setTimeout(r, 2000));
    }

    try {
      const apkPath = await UpdateService.downloadAndInstall(updateInfo.value, (progress) => {
        updateProgress.value = progress;
        if (progress.percent >= 100) {
          updateStatusText.value = '下載完成，正在啟動安裝程序...';
        } else {
          updateStatusText.value = `正在下載更新檔 (${progress.percent}%)...`;
        }
      });
      if (apkPath) {
        downloadedApkPath.value = apkPath;
        updateInstallLaunched.value = true;
        updateStatusText.value = '已交給系統安裝';
      }
      return;
    } catch (e: any) {
      attempt++;
      if (attempt > MAX_RETRIES) {
        isUpdating.value = false;
        updateFailed.value = true;
        updateErrorMsg.value = `已自動重試 ${MAX_RETRIES} 次仍失敗: ${e.message || String(e)}`;
      }
    }
  }
};

/** 安裝畫面沒有出現時，以已下載的 APK 再叫起一次（不重新下載） */
const reopenApkInstaller = async () => {
  if (!downloadedApkPath.value) return;
  try {
    await UpdateService.installDownloadedApk(downloadedApkPath.value);
  } catch (e) {
    reportError('開啟安裝程式', e);
  }
};

const closeUpdateModalAfterInstall = () => {
  showUpdateModal.value = false;
  isUpdating.value = false;
  updateInstallLaunched.value = false;
};

// 在瀏覽器開啟 Release 頁面
const openBrowserRelease = () => {
  if (updateInfo.value.htmlUrl) {
    UpdateService.openReleasePage(updateInfo.value.htmlUrl);
  }
};

const isTvMode = storage.defineSetting('avd_tv_mode', false);

const toggleTvMode = () => {
  isTvMode.value = !isTvMode.value;
  showToast(isTvMode.value ? '已開啟 TV 遙控器模式' : '已恢復 手機模式');
  if (isTvMode.value && !isTauri() && !serverStatus.value.isActive) {
    startLocalServer();
  }
};
void toggleTvMode;

/**
 * 主畫面網路狀態：與 TV 接收模式無關，即使切到 TV 模式也持續在背景探測
 * （不改變 TV 接收模式既有行為），只在畫面上以 `v-show="!isTvMode"` 隱藏顯示。
 */
const networkStatus = useNetworkStatus({
  probe: (timeoutMs) => DownloadService.probeInternetConnectivity(timeoutMs),
  isDeviceOnline: () => navigator.onLine,
  onDeviceOnlineChange: (cb) => {
    const onOnline = () => cb(true);
    const onOffline = () => cb(false);
    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);
    return () => {
      window.removeEventListener('online', onOnline);
      window.removeEventListener('offline', onOffline);
    };
  },
  isPageVisible: () => document.visibilityState === 'visible',
  onVisibilityChange: (cb) => {
    const handler = () => cb(document.visibilityState === 'visible');
    document.addEventListener('visibilitychange', handler);
    return () => document.removeEventListener('visibilitychange', handler);
  },
});
const networkStatusState = networkStatus.state;
const networkStatusText = computed(() => describeNetworkStatus(networkStatusState.value));
/** 精簡標籤佔滿「重整／音訊」兩排高度，文字改為每兩字一行堆疊呈現（如「網路」／「正常」）。 */
const networkStatusBadgeLines = computed(() => {
  const chars = Array.from(networkStatusText.value.main);
  const lines: string[] = [];
  for (let i = 0; i < chars.length; i += 2) {
    lines.push(chars.slice(i, i + 2).join(''));
  }
  return lines;
});

const targetTvIp = storage.defineSetting('avd_target_tv_ip', '');

const showCastListModal = ref(false);
const remoteTasks = ref<any[]>([]);

const pushListToTv = async () => {
  if (!targetTvIp.value) {
    showToast('請輸入 TV 的 IP 位址');
    return;
  }
  
  let targetIp = targetTvIp.value.trim();
  if (targetIp.startsWith('http://')) targetIp = targetIp.replace('http://', '');
  if (targetIp.includes(':')) targetIp = targetIp.split(':')[0];
  
  try {
    // 確保快傳伺服器已啟動
    if (!serverStatus.value.isActive) {
      await startLocalServer();
    }
    
    // 取得正確的 LAN IP（與圖2顯示的一致）
    const serverIp = serverStatus.value.ip || localServerUrl.value;
    if (!serverIp || serverIp.includes('127.0.0.1')) {
      showToast('快傳伺服器尚未啟動，請先在「共享」頁面開啟伺服器');
      return;
    }
    
    // Convert tasks into remote tasks
    // 與持久化共用同一份投影：不把單機的展開狀態與瞬時進度推送到其他裝置
    const pushedTasks = JSON.parse(JSON.stringify(projectTasks(tasks.value)));
    
    // 將 Windows 絕對路徑轉為相對路徑（與 /api/list 的 playUrl 格式一致）
    const rewriteUri = (task: any) => {
      let rawPath = task.filePath || task.mediaUri || '';
      if (!rawPath || rawPath.startsWith('http')) return;
      
      // 統一為正斜線
      rawPath = rawPath.replace(/\\/g, '/');
      
      // 擷取 AVD 資料夾之後的相對路徑
      // 例如 C:/Users/101169/Downloads/AVD/频道主/file.mp3 → 频道主/file.mp3
      const avdMarker = '/AVD/';
      const idx = rawPath.indexOf(avdMarker);
      const relativePath = idx !== -1 ? rawPath.substring(idx + avdMarker.length) : rawPath.split('/').pop() || rawPath;
      
      // 用 encodeURIComponent 對每個層級進行編碼，確保單引號 (') 等字元被正確編碼，避免 VLC 解析錯誤
      const encodedPath = relativePath.split('/').map(encodeURIComponent).join('/');
      task.mediaUri = `${serverIp}/play/${encodedPath}`;
    };
    
    pushedTasks.forEach((t: any) => {
      if (t.type === 'channel' && t.playlists) {
        t.playlists.forEach((p: any) => {
          if (p.subTasks) {
            p.subTasks.forEach((item: any) => rewriteUri(item));
          }
        });
      } else if (t.type !== 'channel') {
        rewriteUri(t);
      }
    });

    const pushUrl = `http://${targetIp}:8080/api/push-tasks`;
    showToast(`正在推播清單至 TV (${targetIp})...`);
    
    const params = new URLSearchParams();
    params.append('postData', JSON.stringify(pushedTasks));
    
    const resp = await fetch(pushUrl, {
      method: 'POST',
      body: params
    });
    
    const data = await resp.json();
    if (data.success) {
      showToast('推播清單成功！請在 TV 上查看。');
      showCastListModal.value = false;
    } else {
      reportError('推播清單至 TV', data.error || '未知錯誤');
    }
  } catch (e: any) {
    showToast(`無法連線至 ${targetIp}:8080，請確認兩端已連上同一 Wi-Fi`);
    console.error('Failed to push list to TV', e);
  }
};

const fetchRemoteTasks = async () => {
  if (isTauri() || !isTvMode.value) return;
  try {
    showToast('正在向本機服務取得清單...');
    const resp = await fetch('http://127.0.0.1:8080/api/get-pushed-tasks');
    if (resp.ok) {
      const dataStr = await resp.text();
      const data = JSON.parse(dataStr);
      if (Array.isArray(data) && data.length > 0) {
        remoteTasks.value = data;
        showToast('清單已更新');
      } else {
        remoteTasks.value = [];
        showToast('目前沒有任何推播清單');
      }
    } else {
      reportError('取得 TV 清單', `HTTP ${resp.status}`);
    }
  } catch (e) {
    showToast('無法取得清單，請確認服務運行中');
  }
};




onMounted(async () => {
  networkStatus.start();
  await storage.hydrate();
  // 設定讀回後才檢查更新，才看得到使用者關掉的開關
  void checkUpdateOnStartup();

  if (taskStore.trimmedOnRestore.value > 0) {
    showToast(`已自動清理 ${taskStore.trimmedOnRestore.value} 筆較舊的任務紀錄`);
  }

  // 主畫面的「連線車機」鈕要先知道有沒有選車機、是否已連線
  void loadCarBluetooth();
  void loadCarSchedule();
  // 主畫面的中廣快捷鈕要知道有哪些頻道、哪一台正在播
  void loadRadioAlarm();

  // 早報鬧鐘若在背景播放失敗，摘要留在原生端等這一刻才寫入錯誤紀錄
  void drainRadioAlarmJournal();

  // 首次啟動（該鍵尚無存值）時自動偵測是否為 TV 裝置
  if (!storage.wasRestored('avd_tv_mode')) {
    try {
      const res = await DownloadService.isTvDevice();
      if (res && res.isTv) {
        isTvMode.value = true;
      }
    } catch (e) {
      console.error('Failed to detect TV device', e);
    }
  }

  // 自動啟動 TV 的快傳伺服器
  if (isTvMode.value && !isTauri()) {
    startLocalServer();
  }
  
  if (!isTauri()) {
    let lastFetchedTasksStr = '';
    setInterval(async () => {
      if (isTvMode.value) {
        try {
          const resp = await fetch('http://127.0.0.1:8080/api/get-pushed-tasks');
          if (resp.ok) {
            const dataStr = await resp.text();
            if (dataStr !== lastFetchedTasksStr) {
              lastFetchedTasksStr = dataStr;
              const data = JSON.parse(dataStr);
              if (Array.isArray(data) && data.length > 0) {
                remoteTasks.value = data;
              } else if (data.length === 0) {
                remoteTasks.value = [];
              }
            }
          }
        } catch (e) {
          // Ignore network errors silently
        }
      }
    }, 3000);
  }

  // 頻道自動追蹤排程：APP 開啟時比對自上次檢查是否已達週期。
  // `checkOnStartup` 預設為 true，維持既有行為；關閉後啟動不補做，
  // 但下方的定時檢查照常運作。
  const checkIntervalMs = (monitorConfig.value.checkIntervalMinutes || 60) * 60 * 1000;
  const timeSinceLastCheck = Date.now() - (monitorConfig.value.lastGlobalCheckTime || 0);
  const checkOnStartup = monitorConfig.value.checkOnStartup !== false;
  if (checkOnStartup && monitorConfig.value.autoCheckEnabled && timeSinceLastCheck >= checkIntervalMs) {
    setTimeout(() => {
      checkAllMonitoredChannels(false);
    }, 3000);
  }

  // 每一分鐘背景核對是否已達下一個檢查週期
  setInterval(() => {
    // 停擺指示的時間節拍：置於 autoCheckEnabled 的判斷之前 ——
    // 使用者關閉自動檢查時，配額抑制仍須能自行到期而讓指示消失。
    uiNow.value = Date.now();
    if (!monitorConfig.value.autoCheckEnabled) return;
    const intervalMs = (monitorConfig.value.checkIntervalMinutes || 60) * 60 * 1000;
    const elapsed = Date.now() - (monitorConfig.value.lastGlobalCheckTime || 0);
    if (elapsed >= intervalMs) {
      checkAllMonitoredChannels(false);
    }
  }, 60000);

  // 啟動時自動修復頻道的識別資訊（名稱與頭像）。
  //
  // 觸發條件刻意是「逐項檢查這個欄位缺了嗎」而非「名稱像不像識別碼」——
  // 舊條件只看名稱，於是「名稱正常但頭像缺失」的頻道永遠不會被修復，
  // 而那正是多數受影響頻道的實際狀態：頻道識別碼與 /channel/... 形式的
  // 網址在解析時根本不產生頭像，名稱卻可能自其他來源取得。
  setTimeout(async () => {
    for (const channel of monitoredChannels.value) {
      if (!needsIdentityRepair(channel)) continue;
      try {
        const identity = await DownloadService.fetchChannelIdentity(channel.channelId, {
          api: buildApiOptions(channel),
        });
        // 兩者各自獨立採用 —— 只取到其一時，取到的那個仍要用上
        if (identity.title) channel.title = identity.title;
        if (identity.thumbnail) channel.thumbnail = identity.thumbnail;
      } catch (e) {
        console.warn(`修復頻道識別資訊失敗 (${channel.channelId}):`, e);
      }
    }
  }, 5000);
});

interface MonitoredChannel {
  channelId: string;
  title: string;
  thumbnail: string;
  enabled: boolean;
  lastPublishedTime?: number;
  lastCheckTime?: number;
  lastKnownVideoId?: string;
  lastVideoTitle?: string;
  /**
   * 該頻道的 uploads 播放清單識別碼（API 通道用）。
   * 終生不變，故查得後即快取，之後不再查詢。非機密（可由頻道 ID 推得），
   * 無須遮蔽；舊備份缺此欄位時回到前綴推導。
   */
  uploadsPlaylistId?: string;
  /**
   * 標題關鍵字篩選。空陣列代表無篩選（全量追蹤）。
   *
   * 頻道物件有三個建構點（頻道管理彈窗新增、網址列自動加入追蹤、還原匯入）
   * 加上持久化反序列化，四處皆須經 `normalizeChannelKeywords` 產生此欄位，
   * 且一律寫入 `[]` 而非留 `undefined`，使後續 UI 與檢查不必反覆處理該形態。
   */
  keywords?: string[];
}

interface ChannelMonitorConfig {
  autoCheckEnabled: boolean;
  checkIntervalMinutes: number;
  lastGlobalCheckTime: number;
  /**
   * 應用程式啟動時是否補做一次檢查（距上次檢查已達間隔時）。
   * 預設 `true` 以維持既有行為 —— 既有使用者升級後不應感到行為改變。
   */
  checkOnStartup?: boolean;
  /**
   * API 配額耗盡的抑制解除時點（下一個太平洋時間午夜）。
   * 此時點之前一律跳過頻道檢查 —— 配額耗盡後在重置前的每次請求都必然
   * 失敗，不抑制的話每個頻道每輪都要白付一次失敗往返。
   * 必須持久化：app 重啟頻繁，只放記憶體會讓抑制失效而恢復白打。
   */
  apiQuotaSuppressedUntil?: number;
  /**
   * 被 API 拒絕的金鑰指紋。與當前金鑰指紋相符時停止追蹤。
   * 綁定金鑰內容而非時間 —— 無效金鑰不會因時間而變有效，
   * 但「使用者換了金鑰」是明確可偵測的解除條件。存指紋而非金鑰本身。
   */
  apiRejectedKeyFingerprint?: string;
  /**
   * 當日 API 用量估算（單位）與其計數週期結束時點。
   * **估算值**：API 不提供查詢自身用量的端點，同專案被其他工具使用、
   * 同一金鑰用於多台裝置皆會使此值低於實際。持久化以免重啟後歸零。
   */
  apiUnitsUsedToday?: number;
  apiUnitsResetAt?: number;
}

const monitoredChannels = storage.defineSetting<MonitoredChannel[]>('avd_monitored_channels', [], {
  deserialize: (raw) => {
    const list = typeof raw === 'string' ? JSON.parse(raw || '[]') : (raw ?? []);
    if (!Array.isArray(list)) return [];
    // 向下相容：舊資料只有 lastCheckTime，且不含 keywords 欄位。
    //
    // 頭像亦在此正規化：舊版本取不到頭像時會存入 YouTube 網站圖示的網址，
    // 那會讓畫面把通用標誌當成「已取得的頭像」顯示，也讓修復判定略過該頻道。
    // 一律折算為空字串，使其進入待修復狀態。
    return list.map((c: any) => ({
      ...c,
      lastPublishedTime: c.lastPublishedTime || c.lastCheckTime || 0,
      thumbnail: isGenericChannelThumbnail(c?.thumbnail) ? '' : c.thumbnail,
      keywords: normalizeChannelKeywords(c?.keywords).keywords,
    }));
  },
});

const monitorConfig = storage.defineSetting<ChannelMonitorConfig>('avd_monitor_config', {
  autoCheckEnabled: true,
  checkIntervalMinutes: 60,
  lastGlobalCheckTime: 0,
  checkOnStartup: true,
}, {
  deserialize: (raw, defaultValue) => {
    try {
      const parsed = typeof raw === 'string' ? JSON.parse(raw || '{}') : (raw ?? {});
      // 舊備份可能帶有已移除的 enableYtDlpFallback：規格要求該欄位 MUST 被
      // 忽略，MUST NOT 因其存在而拒絕匯入。多餘的鍵在此自然被忽略。
      return { ...defaultValue, ...(parsed as object) };
    } catch {
      return defaultValue;
    }
  },
});

// API 金鑰刻意存為獨立設定鍵，不放進 ChannelMonitorConfig：
// 規格要求金鑰 MUST NOT 出現在頻道備份中。頻道匯出目前只序列化
// monitoredChannels，所以放 monitorConfig 目前也不會被帶出 —— 但那是巧合
// 而非保證，日後若有人把設定納入備份或雲端同步就會順帶外洩，且不會有任何
// 測試失敗來提醒。獨立鍵讓「不得匯出」成為結構性事實。
const youtubeApiKey = storage.defineSetting('avd_youtube_api_key', '');

/** NFC 讀卡機的歷史紀錄；還原時濾掉壞資料並截斷至 50 筆（design.md D6） */
const nfcHistory = storage.defineSetting<NfcHistoryEntry[]>('avd_nfc_history', [], {
  deserialize: (raw) => sanitizeNfcHistory(raw),
});

// 本輪 API 通道的狀態，供檢查結果回饋使用（每輪開始時重設）。
// 名稱刻意是「耗盡」而非「降級」—— 已無備援可降級，配額耗盡即完全停擺。
let apiQuotaExhaustedThisRound = false;
let apiKeyRejectedThisRound = false;

/**
 * 產生傳給頻道擷取各函式的 API 選項。
 *
 * 五個呼叫點（檢查迴圈、直播狀態、加入頻道、名稱修復、模擬測試）共用同一份，
 * 使抑制狀態一致 —— 否則模擬入口會在配額已耗盡時仍逐一白打 API。
 * 金鑰為空時仍回傳選項（`apiKey` 為空字串），由被呼叫端判定為「未設金鑰」
 * 而拋出可辨識的停擺錯誤 —— 回傳 undefined 會讓停擺原因在此處就被抹平。
 */
const buildApiOptions = (channel?: MonitoredChannel) => {
  const apiKey = youtubeApiKey.value.trim();

  return {
    apiKey,
    now: Date.now(),
    quotaSuppressedUntil: monitorConfig.value.apiQuotaSuppressedUntil,
    rejectedKeyFingerprint: monitorConfig.value.apiRejectedKeyFingerprint,
    uploadsPlaylistId: channel?.uploadsPlaylistId,
    onResolved: (uploadsPlaylistId: string) => {
      if (channel) channel.uploadsPlaylistId = uploadsPlaylistId;
      // 成功即代表金鑰可用，清掉可能殘留的被拒指紋
      if (monitorConfig.value.apiRejectedKeyFingerprint) {
        monitorConfig.value.apiRejectedKeyFingerprint = undefined;
      }
    },
    onUnitsConsumed: (units: number) => {
      const next = addApiUnits(
        { used: monitorConfig.value.apiUnitsUsedToday || 0, resetAt: monitorConfig.value.apiUnitsResetAt || 0 },
        units,
        Date.now()
      );
      monitorConfig.value.apiUnitsUsedToday = next.used;
      monitorConfig.value.apiUnitsResetAt = next.resetAt;
    },
    onError: (kind: ApiErrorKind) => {
      if (kind === 'quota') {
        // 配額為每日額度，重置前的每次請求都必然失敗 —— 抑制到下一個
        // 太平洋時間午夜，並持久化以免重啟後恢復白打
        monitorConfig.value.apiQuotaSuppressedUntil = nextQuotaResetTime(Date.now());
        apiQuotaExhaustedThisRound = true;
      } else if (kind === 'key') {
        // 綁定金鑰指紋而非時間：無效金鑰不會因時間而變有效
        monitorConfig.value.apiRejectedKeyFingerprint = apiKeyFingerprint(apiKey);
        apiKeyRejectedThisRound = true;
      }
      // 'other'（5xx、網路錯誤）不抑制 —— 那是暫時性狀況，下輪值得再試
    },
    onFailure: (context: string, error: unknown) => {
      journalOnly(channel ? `${context}「${channel.title}」` : context, error);
    },
  };
};

/**
 * 只寫入日誌、不向使用者提示。
 *
 * 與 `reportError` 的差別在於它不彈 Toast —— 用於那些**不該逐一騷擾使用者**
 * 但確實改變了結果的失敗（逐頻道失敗由輪末的總結提示統一告知）。
 * 寫入失敗絕不可讓原本的錯誤處理更糟：這裡本來就已經在錯誤路徑上了。
 */
const journalOnly = (context: string, error: unknown) => {
  try {
    errorLog.value = appendErrorEntry(errorLog.value, {
      time: Date.now(),
      context,
      message: (error as any)?.message || String(error),
    });
  } catch (e) {
    console.error('寫入錯誤日誌失敗', e);
  }
};

// ============================================================================
// 追蹤停擺的持續狀態指示
// ============================================================================

/**
 * 驅動停擺指示的時間戳，每分鐘遞進一次。
 *
 * 配額抑制會於太平洋時間午夜自行解除，而 `Date.now()` 不是響應式的 ——
 * 少了這個節拍，指示會在恢復後仍掛著，直到使用者重開彈窗才消失。
 */
const uiNow = ref(Date.now());

/** 目前的追蹤可用狀態。停擺原因三者的解法不同，故不併為布林。 */
const trackingStatus = computed<ChannelTrackingStatus>(() => channelTrackingStatus({
  apiKey: youtubeApiKey.value.trim(),
  now: uiNow.value,
  quotaSuppressedUntil: monitorConfig.value.apiQuotaSuppressedUntil,
  rejectedKeyFingerprint: monitorConfig.value.apiRejectedKeyFingerprint,
}));

/**
 * 頻道管理彈窗頂部的持續停擺指示；正常運作時為 `null`（不顯示任何東西）。
 *
 * 移除備援後 API 不可用即等於追蹤完全停止，一則飄過的 Toast 不足以讓
 * 使用者察覺 —— 錯過那一則可能數日後才發現完全沒有新片。
 */
const trackingNotice = computed(() => describeTrackingStatus(trackingStatus.value, {
  quotaResetAt: monitorConfig.value.apiQuotaSuppressedUntil,
}));

// ============================================================================
// 檢查間隔與其安全下限
// ============================================================================

/** 啟用中的頻道數 —— 間隔下限與配額估算皆以此為輸入。 */
const enabledChannelCount = computed(() => monitoredChannels.value.filter(c => c.enabled).length);

/** 目前頻道數下的間隔下限（分鐘）。 */
const intervalFloorMinutes = computed(() => checkIntervalFloorMinutes(enabledChannelCount.value));

/** 下限的依據說明，直接顯示於設定旁 —— 使用者看得懂為什麼是這個數字。 */
const intervalFloorReason = computed(() => describeCheckIntervalFloor(enabledChannelCount.value));

/**
 * 既有間隔是否已低於目前頻道數的下限。
 *
 * 使用者在設定短間隔後新增頻道，下限會隨之提高而使既有設定失效 ——
 * 規格要求此情形 MUST 於頻道管理介面告知，MUST NOT 在使用者未察覺的
 * 情況下持續以會耗盡配額的頻率檢查。
 */
const intervalBelowFloor = computed(
  () => (monitorConfig.value.checkIntervalMinutes || 0) < intervalFloorMinutes.value
);

/**
 * 「啟動時檢查」的開關。
 *
 * 以可寫 computed 承接，使 `undefined`（既有使用者的舊設定尚無此欄位）
 * 一律讀成 `true` —— 預設 MUST 維持既有行為，升級後不應感到行為改變。
 */
const checkOnStartupEnabled = computed({
  get: () => monitorConfig.value.checkOnStartup !== false,
  set: (v: boolean) => { monitorConfig.value.checkOnStartup = v; },
});

/** 檢查間隔的編輯草稿（分鐘）。 */
const checkIntervalDraft = ref(String(monitorConfig.value.checkIntervalMinutes || 60));

watch(() => monitorConfig.value.checkIntervalMinutes, (v) => {
  checkIntervalDraft.value = String(v || 60);
});

/**
 * 套用檢查間隔設定。
 *
 * 低於下限時 MUST NOT 靜默接受 —— 那是一個必然耗盡配額的設定，而移除
 * 備援後配額耗盡等於追蹤完全停止。此處直接拒絕並回退草稿，同時說明下限
 * 的依據（頻道數與每日配額）。
 */
const applyCheckInterval = () => {
  const parsed = Math.floor(Number(checkIntervalDraft.value));
  const floor = intervalFloorMinutes.value;

  if (!Number.isFinite(parsed) || parsed <= 0) {
    checkIntervalDraft.value = String(monitorConfig.value.checkIntervalMinutes || 60);
    showToast('請輸入正整數的檢查間隔（分鐘）');
    return;
  }

  if (parsed < floor) {
    checkIntervalDraft.value = String(monitorConfig.value.checkIntervalMinutes || 60);
    showToast({
      message: `檢查間隔不得低於 ${floor} 分鐘。${intervalFloorReason.value}`,
      duration: 6000,
      closeOnClick: true,
    });
    return;
  }

  monitorConfig.value.checkIntervalMinutes = parsed;
  showToast(`已將檢查間隔設為 ${parsed} 分鐘`);
};

// ---- YouTube Data API 金鑰編輯（草稿式） ----
//
// 與關鍵字編輯器同形式：編輯期間只改草稿，按「儲存」才寫回設定，
// 「取消」有明確語意。金鑰預設以 password 型態顯示 —— 規格要求
// MUST NOT 預設以明文完整顯示，使用者可自行切換為可見。
/**
 * 配額歸零時點的**當地**時間字串。
 *
 * Google 的配額於太平洋時間午夜重置，換算到其他時區往往落在白天 ——
 * 台灣是下午三點。只寫「太平洋時間午夜」對使用者毫無意義，而且數字在
 * 下午突然歸零看起來就是 bug。故直接顯示當地時鐘時間。
 */
const apiQuotaResetLocalTime = computed(() =>
  new Date(monitorConfig.value.apiUnitsResetAt || nextQuotaResetTime(Date.now()))
    .toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
);

/** 當日已用單位（跨日後自動回 0，不殘留昨日數字）。 */
const apiUnitsUsedToday = computed(() => currentApiUnitsUsed(
  { used: monitorConfig.value.apiUnitsUsedToday || 0, resetAt: monitorConfig.value.apiUnitsResetAt || 0 },
  Date.now()
));

const showApiKeyDialog = ref(false);
const apiKeyDraft = ref('');
const apiKeyVisible = ref(false);

const openApiKeyEditor = () => {
  apiKeyDraft.value = youtubeApiKey.value;
  apiKeyVisible.value = false;
  showApiKeyDialog.value = true;
};

const onApiKeyDialogBeforeClose = (action: string): boolean => {
  // 取消：草稿丟棄，設定不受影響
  if (action !== 'confirm') return true;

  const next = apiKeyDraft.value.trim();
  const changed = next !== youtubeApiKey.value.trim();
  youtubeApiKey.value = next;

  if (changed) {
    // 換了金鑰即解除「金鑰無效」的抑制；配額抑制與金鑰無關，刻意不動
    monitorConfig.value.apiRejectedKeyFingerprint = undefined;
    apiKeyRejectedThisRound = false;
  }

  showToast(next
    ? '已儲存 API 金鑰，頻道追蹤將於下次檢查恢復'
    : '已清除 API 金鑰，頻道追蹤將停止運作（下載與播放清單解析不受影響）');
  return true;
};

/** 頻道頭像尚未取得時的中性佔位字元：頻道名的第一個字。 */
const channelInitial = (channel: MonitoredChannel): string => {
  const text = (channel?.title || '').trim();
  return text ? Array.from(text)[0] : '';
};

const showChannelModal = ref(false);

/** 開啟頻道管理彈窗時重新取樣時間，使停擺指示立即反映當下狀態。 */
watch(showChannelModal, (open) => {
  if (open) uiNow.value = Date.now();
});
const isAddingManualChannel = ref(false);
const isCheckingChannels = ref(false);

/**
 * 本輪檢查的進度。`total` 為 0 代表沒有進行中的檢查。
 *
 * 自動輪詢**同樣更新**此狀態（成本近乎為零，且彈窗開著時使用者就看得到），
 * 但不為自動輪詢額外彈出任何提示 —— 少了這個更新，彈窗開著時自動輪詢啟動，
 * 使用者會看到按鈕在轉圈卻沒有任何進度，反而更困惑。
 */
const checkProgress = ref<ChannelCheckProgress>({ done: 0, total: 0, currentTitle: '' });

/** 進度文案；沒有進行中的檢查時為空字串。 */
const checkProgressText = computed(() => describeCheckProgress(checkProgress.value));
const manualChannelInput = ref('');

const addManualChannel = async () => {
  if (!manualChannelInput.value.trim()) {
    showToast('請輸入頻道網址或 @handle');
    return;
  }

  isAddingManualChannel.value = true;
  try {
    const res = await DownloadService.resolveYouTubeChannel(manualChannelInput.value.trim());
    if (monitoredChannels.value.some(c => c.channelId === res.channelId)) {
      showToast('此頻道已在追蹤清單中');
      return;
    }

    let channelTitle = res.title || '';
    // 防護：如果 title 是頻道 ID (UC 開頭 24 字元)，視為無效
    if (channelTitle.startsWith('UC') && channelTitle.length === 24) {
      channelTitle = '';
    }
    // 解析階段可能取不到頭像（頻道識別碼與 /channel/... 形式的網址一律取不到），
    // 留空以進入「待修復」狀態，而非填入平台通用標誌把問題藏起來。
    let channelThumbnail = res.thumbnail || '';
    let latestVid = '';
    let latestTitle = '';
    let latestPubTime = 0;
    try {
      // 尚未建立頻道物件，故不帶快取的 uploads 清單識別碼；
      // 首次成功後由檢查迴圈的 onResolved 寫入該頻道並快取。
      const latest = await DownloadService.fetchChannelVideos(res.channelId, {
        api: buildApiOptions()
      });
      if (latest && latest.length > 0) {
        latestVid = latest[0].videoId;
        latestTitle = latest[0].title;
        latestPubTime = latest[0].publishedTime || 0;
      }
      // 名稱或頭像缺其一即查詢；兩者來自同一個請求，不分開打。
      // 失敗不阻擋加入，退回使用者輸入的內容，待後續修復自動補上。
      if (!channelTitle || !channelThumbnail) {
        const identity = await DownloadService.fetchChannelIdentity(res.channelId, {
          api: buildApiOptions(),
        });
        if (!channelTitle) channelTitle = identity.title;
        if (!channelThumbnail) channelThumbnail = identity.thumbnail;
      }
    } catch (e) {
      console.warn('加入頻道時的初次擷取略過（不阻擋加入）', e);
    }
    // 最終退回：以使用者輸入作為暫時名稱。名稱屬輔助資訊，取不到
    // 不得阻擋加入 —— 後續檢查成功時由啟動時的名稱修復自動補上。
    if (!channelTitle) {
      channelTitle = manualChannelInput.value.trim();
    }

    monitoredChannels.value.push({
      channelId: res.channelId,
      title: channelTitle,
      thumbnail: channelThumbnail,
      enabled: true,
      lastPublishedTime: latestPubTime || Date.now(),
      lastCheckTime: Date.now(),
      lastKnownVideoId: latestVid,
      lastVideoTitle: latestTitle,
      // 一律寫入 []（而非留 undefined），使後續 UI 與檢查不必處理該形態
      keywords: []
    });

    manualChannelInput.value = '';
    showToast(`成功加入頻道追蹤！`);
  } catch (e: any) {
    reportError('加入頻道', e);
  } finally {
    isAddingManualChannel.value = false;
  }
};

const removeMonitoredChannel = (channelId: string) => {
  monitoredChannels.value = monitoredChannels.value.filter(c => c.channelId !== channelId);
  showToast('已取消追蹤');
};

const clearAllChannels = () => {
  showDialog({
    title: '確認清空',
    message: '確定要清空所有追蹤的頻道嗎？',
    showCancelButton: true
  }).then(() => {
    monitoredChannels.value = [];
    showToast('已清空追蹤清單');
  }).catch(() => {});
};

// ---- 頻道標題關鍵字編輯（草稿式） ----
//
// 草稿與訂閱分離：編輯期間只改 keywordDraft，按「確認」才寫回頻道物件。
// 這讓「取消」有明確語意。註：useStorage 的 watch 已是 { deep: true }，
// 原地修改 keywords 陣列一樣會持久化，因此草稿式並非持久化的必要條件，
// 純粹是編輯語意的選擇 —— 不需為此額外替換整個頻道物件。
const showKeywordDialog = ref(false);
const keywordEditingChannelId = ref('');
const keywordEditingChannelTitle = ref('');
const keywordDraft = ref<string[]>([]);
const keywordInput = ref('');
const keywordRejections = ref<string[]>([]);

const openKeywordEditor = (channel: MonitoredChannel) => {
  keywordEditingChannelId.value = channel.channelId;
  keywordEditingChannelTitle.value = channel.title;
  keywordDraft.value = channelKeywords(channel);
  keywordInput.value = '';
  keywordRejections.value = [];
  showKeywordDialog.value = true;
};

/**
 * 把輸入框內容併入草稿。Enter 與逗號（半形 `,`／全形 `，`）皆為分隔符。
 *
 * 正規化與上限檢查全交由 normalizeChannelKeywords，UI 只負責顯示它回傳的
 * 拒絕原因 —— 超限一律拒絕並提示，不靜默截斷。
 */
const commitKeywordInput = (): boolean => {
  const raw = keywordInput.value;
  if (!raw.trim()) {
    keywordRejections.value = [];
    return true;
  }
  const merged = [...keywordDraft.value, ...raw.split(/[,，]/)];
  const { keywords, rejections } = normalizeChannelKeywords(merged);
  keywordDraft.value = keywords;
  keywordRejections.value = rejections;
  keywordInput.value = '';
  return rejections.length === 0;
};

const removeKeywordAt = (index: number) => {
  keywordDraft.value = keywordDraft.value.filter((_, i) => i !== index);
  keywordRejections.value = [];
};

const clearKeywordDraft = () => {
  keywordDraft.value = [];
  keywordInput.value = '';
  keywordRejections.value = [];
};

/**
 * 對話框關閉前的守門。
 *
 * 走 before-close 而非 @confirm：van-dialog 的確認鈕會無條件關閉，
 * 若在 @confirm 內發現超限而想留住使用者，對話框早已關掉、拒絕原因
 * 也就看不到了 —— 那正是「靜默截斷」的另一種形式。
 */
const onKeywordDialogBeforeClose = (action: string): boolean => {
  // 取消：草稿直接丟棄，訂閱不受影響
  if (action !== 'confirm') return true;

  // 先把輸入框殘留文字併入，避免使用者打完字直接按確認而遺失該項
  if (!commitKeywordInput()) {
    // 有項目被拒絕：留在對話框讓使用者看見原因，不靜默套用
    return false;
  }

  const target = monitoredChannels.value.find(c => c.channelId === keywordEditingChannelId.value);
  if (target) {
    target.keywords = normalizeChannelKeywords(keywordDraft.value).keywords;
    showToast(target.keywords.length
      ? `已設定 ${target.keywords.length} 個關鍵字`
      : '已清空關鍵字，恢復追蹤全部影片');
  }
  return true;
};

/** 頻道卡片上的關鍵字入口文案。 */
const keywordEntryLabel = (channel: MonitoredChannel): string => {
  const count = channel.keywords ? channel.keywords.length : 0;
  return count > 0 ? `關鍵字 ${count}` : '全部影片';
};


// 頻道本地與雲端備份/還原功能
const channelFileInputRef = ref<HTMLInputElement | null>(null);


const exportChannelsJson = async () => {
  if (monitoredChannels.value.length === 0) {
    showToast('目前沒有已追蹤的頻道可備份');
    return;
  }
  const backupData = {
    version: version,
    backupTime: Date.now(),
    channels: monitoredChannels.value
  };
  const jsonStr = JSON.stringify(backupData, null, 2);
  const now = new Date();
  const dateStr = `${now.getFullYear()}${String(now.getMonth() + 1).padStart(2, '0')}${String(now.getDate()).padStart(2, '0')}`;
  const fileName = `avd_channels_${dateStr}.json`;

  if (!isTauri()) {
    // Android (Capacitor) 環境：使用 Filesystem 與 Share
    try {
      const result = await Filesystem.writeFile({
        path: fileName,
        data: jsonStr,
        directory: Directory.Cache,
        encoding: Encoding.UTF8
      });
      await Share.share({
        title: `匯出 AVD 頻道備份 (${dateStr})`,
        url: result.uri,
        dialogTitle: `儲存或分享頻道備份 (${dateStr})`
      });
      showToast(`已成功匯出 ${monitoredChannels.value.length} 個頻道備份！`);
    } catch (e: any) {
      reportError('匯出頻道清單', e);
    }
  } else {
    // Windows (Tauri) 環境：使用原生存檔對話框
    try {
      const filePath = await save({
        filters: [{
          name: 'JSON',
          extensions: ['json']
        }],
        defaultPath: fileName,
      });
      if (filePath) {
        await writeTextFile(filePath, jsonStr);
        showToast(`已成功匯出 ${monitoredChannels.value.length} 個頻道備份！`);
      }
    } catch (e: any) {
      reportError('匯出頻道清單', e);
    }
  }
};

const triggerImportChannels = () => {
  if (channelFileInputRef.value) {
    channelFileInputRef.value.value = '';
    channelFileInputRef.value.click();
  }
};

const showRestoreSheet = ref(false);
const restoreIncomingChannels = ref<any[]>([]);
const restoreSourceName = ref('');
const restoreActions = [
  { name: '合併現有', subname: '保留現有頻道並自動去重加入' },
  { name: '覆蓋現有', subname: '以備份檔完全取代現有清單', color: '#ee0a24' }
];

/**
 * 由備份項目建構頻道物件。覆蓋與合併兩條還原路徑共用，確保關鍵字
 * 正規化只有一處實作 —— 缺少欄位的舊版備份、含非字串／空白／重複值的
 * 備份，皆在此收斂為正規化後的陣列。
 *
 * @param anchor 已由 conservativeAnchor 決定的時間錨點；`undefined`
 *   代表兩方皆無有效錨點，此時**不得**以當下時間建立錨點 —— 連
 *   `lastCheckTime` 也必須留空，否則 `channelBaseline` 的向下相容鏈
 *   （`lastPublishedTime || lastCheckTime || 0`）會讓污染從該欄位復活。
 */
const buildRestoredChannel = (c: any, anchor?: number): MonitoredChannel => ({
  channelId: c.channelId,
  title: c.title || c.channelId,
  // 留空即進入「待修復」狀態，由啟動時的識別資訊修復補上。
  // 舊備份可能帶有平台通用標誌的網址，一併視為未取得。
  thumbnail: isGenericChannelThumbnail(c.thumbnail) ? '' : c.thumbnail,
  enabled: c.enabled !== false,
  lastPublishedTime: anchor,
  lastCheckTime: anchor,
  lastKnownVideoId: c.lastKnownVideoId || '',
  lastVideoTitle: c.lastVideoTitle || '',
  keywords: normalizeChannelKeywords(c?.keywords).keywords,
});

/** 備份項目中的時間錨點（沿用既有的向下相容鏈）。 */
const backupAnchorOf = (c: any): number | undefined =>
  c?.lastPublishedTime || c?.lastCheckTime || undefined;

const onRestoreActionSelect = (action: any) => {
  const validChannels = restoreIncomingChannels.value;
  if (action.name === '覆蓋現有') {
    // 覆蓋：錨點取本機與備份中較舊者。
    // 關鍵字改變了錨點的語意（推進不再只代表「已下載」，也代表「已略過」），
    // 直接採用備份中較新的錨點會使未設關鍵字的本機裝置永久漏掉那批影片。
    const localAnchors = new Map(
      monitoredChannels.value.map(c => [c.channelId, c.lastPublishedTime || c.lastCheckTime || undefined])
    );
    monitoredChannels.value = validChannels.map(c =>
      buildRestoredChannel(c, conservativeAnchor(localAnchors.get(c.channelId), backupAnchorOf(c)))
    );
    showToast(`已覆蓋還原 ${monitoredChannels.value.length} 個頻道！`);
  } else if (action.name === '合併現有') {
    // 合併：新增頻道採用備份錨點；已存在的頻道維持本機錨點與關鍵字不變
    let added = 0;
    let keptLocalKeywords = 0;
    validChannels.forEach(c => {
      if (!monitoredChannels.value.some(existing => existing.channelId === c.channelId)) {
        monitoredChannels.value.push(buildRestoredChannel(c, backupAnchorOf(c)));
        added++;
      } else if (normalizeChannelKeywords(c?.keywords).keywords.length > 0) {
        // 依既有去重規則保留本機頻道，其關鍵字不得被匯入值覆寫或合併；
        // 但必須告知使用者，否則會誤以為關鍵字已同步
        keptLocalKeywords++;
      }
    });
    const keptHint = keptLocalKeywords > 0
      ? `（${keptLocalKeywords} 個頻道已存在，保留本機關鍵字設定、未套用匯入值）`
      : '';
    showToast(`合併完成！新增了 ${added} 個頻道 (現共 ${monitoredChannels.value.length} 個)${keptHint}`);
  }
  showRestoreSheet.value = false;
};

const confirmRestoreChannels = (incomingChannels: any[], sourceName: string) => {
  const validChannels = incomingChannels.filter(c => c && c.channelId && typeof c.channelId === 'string');
  if (validChannels.length === 0) {
    showToast('備份檔案中無有效的頻道資料');
    return;
  }
  restoreIncomingChannels.value = validChannels;
  restoreSourceName.value = sourceName;
  showRestoreSheet.value = true;
};

const handleChannelFileChange = (e: Event) => {
  const target = e.target as HTMLInputElement;
  if (!target.files || target.files.length === 0) return;
  const file = target.files[0];
  const reader = new FileReader();
  reader.onload = (event) => {
    try {
      const content = event.target?.result as string;
      const parsed = JSON.parse(content);
      const incoming = Array.isArray(parsed) ? parsed : (parsed.channels || []);
      if (!Array.isArray(incoming) || incoming.length === 0) {
        showToast('備份檔案中無頻道資料');
        return;
      }
      confirmRestoreChannels(incoming, '本地檔案');
    } catch (err: any) {
      reportError('讀取頻道備份', err);
    }
  };
  reader.readAsText(file);
};


/**
 * 將計算出的錨點寫回頻道。`anchor` 為 null 時完全不動任何欄位 ——
 * 包含 lastCheckTime：`lastPublishedTime || lastCheckTime` 的向下相容鏈
 * 會讓單獨更新的 lastCheckTime 把當下時間當成基準復活。
 */
const applyChannelAnchor = (channel: MonitoredChannel, anchor: ChannelAnchor | null, now: number) => {
  if (!anchor) return;
  channel.lastPublishedTime = anchor.publishedTime;
  channel.lastCheckTime = now;
  channel.lastKnownVideoId = anchor.videoId;
  channel.lastVideoTitle = anchor.title;
};

/**
 * 已提示過的停擺原因。
 *
 * 未設金鑰的狀態會持續存在，而自動排程每分鐘核對一次 —— 沒有這道抑制，
 * 使用者會被同一則提示反覆騷擾。手動檢查不受此限（使用者主動點的，
 * 必須得到回應），停擺原因改變時也會再提示一次。
 */
let notifiedBlockedStatus: ChannelTrackingStatus | '' = '';

/**
 * 已**入帳**的停擺原因。與上方的提示抑制刻意分成兩份變數。
 *
 * 兩者的規則不同：手動檢查一律提示（使用者主動點的，必須得到回應），
 * 但日誌不該因為使用者多按幾次就多寫幾筆。共用一份會讓其中一邊的規則
 * 悄悄污染另一邊。
 *
 * **不持久化**：app 重啟是一個合理的新觀測點，「開啟時追蹤仍是停擺的」
 * 本身就值得留一筆，而其頻率天然被「使用者多久開一次 app」限制住。
 * 反過來若持久化，停擺開始那天寫的一筆早被之後的紀錄擠出保留範圍，
 * 而之後就再也不寫了 —— 使用者可能永遠看不到任何線索。
 */
let journaledBlockedStatus: ChannelTrackingStatus | '' = '';

/** 依「只記轉換」規則將停擺狀況入帳。 */
const journalTrackingStatus = (current: ChannelTrackingStatus | '') => {
  const status = current === 'ok' ? '' : current;
  const decision = decideJournalTransition(journaledBlockedStatus, status);
  journaledBlockedStatus = decision.nextJournaled as ChannelTrackingStatus | '';

  if (decision.kind === 'none') return;
  if (decision.kind === 'cleared') {
    journalOnly('頻道追蹤（已恢復）', '停擺狀況已解除，追蹤恢復運作');
    return;
  }
  journalOnly('頻道追蹤（已停止）', describeTrackingBlocked(status as ChannelTrackingStatus));
};

/**
 * 追蹤狀態一改變就入帳，不必等使用者按任何按鈕。
 *
 * 少了這道，**填回金鑰卻沒有手動檢查**時「已恢復」永遠不會被記錄，
 * 而規格要求「停了多久」須能自日誌讀出；配額於太平洋時間午夜自行重置的
 * 恢復同理 —— 那是使用者完全沒有操作的時刻。
 *
 * 與各入口的明確呼叫並存而不衝突：`decideJournalTransition` 對相同狀態
 * 一律回傳 `none`，故重複呼叫不會多寫。兩者的分工是「watch 捕捉**轉換**、
 * 明確呼叫捕捉**首次觀測**」—— app 啟動時若本來就停擺，狀態從頭到尾
 * 沒有改變過，watch 不會觸發，得靠檢查時的明確呼叫記下那一筆。
 */
watch(trackingStatus, (status) => {
  journalTrackingStatus(status);
});

/** 停擺原因對應的檢查回饋文案。 */
const describeTrackingBlocked = (status: ChannelTrackingStatus): string => {
  if (status === 'missing_key') return describeMissingKeyCheck();
  if (status === 'key_rejected') return describeApiKeyRejected();
  if (status === 'quota_exhausted') return describeApiQuotaExhausted();
  return '';
};

const checkAllMonitoredChannels = async (isManual = false) => {
  if (isCheckingChannels.value) return;
  if (!monitorConfig.value.autoCheckEnabled && !isManual) return;

  const enabledChannels = monitoredChannels.value.filter(c => c.enabled);
  if (enabledChannels.length === 0) {
    if (isManual) showToast('目前沒有啟用的追蹤頻道');
    return;
  }

  // 追蹤停擺時 MUST NOT 發出任何頻道影片擷取請求，且 MUST 明確告知原因。
  // 刻意不更新 lastGlobalCheckTime —— 本輪什麼都沒檢查，記為已檢查會讓
  // 使用者補上金鑰後還要再等一個完整間隔。
  uiNow.value = Date.now();
  const blockedNow = trackingStatus.value;
  if (blockedNow !== 'ok') {
    // 入帳與提示分頭判斷：提示可因手動檢查而重複，日誌只記轉換
    journalTrackingStatus(blockedNow);
    if (isManual || notifiedBlockedStatus !== blockedNow) {
      notifiedBlockedStatus = blockedNow;
      showToast({ message: describeTrackingBlocked(blockedNow), duration: 6000, closeOnClick: true });
    }
    return;
  }
  journalTrackingStatus('ok');
  notifiedBlockedStatus = '';

  isCheckingChannels.value = true;
  checkProgress.value = { done: 0, total: enabledChannels.length, currentTitle: '' };
  if (isManual) showToast(`正在檢查 ${enabledChannels.length} 個頻道...`);

  apiQuotaExhaustedThisRound = false;
  apiKeyRejectedThisRound = false;

  let newVideoCount = 0;
  // 符合既有新片條件、但未命中關鍵字而未建立任務的影片數（K）。
  // 與 newVideoCount（N）互斥：命中但因直播／狀態未知而未處理者兩者皆不計入。
  let keywordFilteredCount = 0;
  let failedCount = 0;
  // 其中屬「裝置連不上網」者。全數為此類時，總結文案才指向連線問題。
  let offlineFailureCount = 0;
  const now = Date.now();
  // 提早停止：偵測到裝置網路層錯誤即中止本輪（裝置連不上網，剩餘頻道不可能有不同結果）。
  let stoppedEarly = false;
  let skippedChannelCount = 0;
  // 本輪中途才停擺（配額在本輪耗盡，或金鑰被拒而觸發抑制）—— 其餘頻道必然同一結果。
  let blockedMidRound: ChannelTrackingStatus | '' = '';

  for (let i = 0; i < enabledChannels.length; i++) {
    const channel = enabledChannels[i];
    // 進度在該頻道**開始前**更新 —— 卡住時停留的正是那個頻道的名稱，
    // 使用者據此指認是誰造成等待。更新後若不讓出一次事件迴圈，
    // 整段同步走完前畫面不會重繪，進度會一次跳到底而失去意義。
    checkProgress.value = { done: i, total: enabledChannels.length, currentTitle: channel.title };
    await nextTick();
    try {
      const videos = await DownloadService.fetchChannelVideos(channel.channelId, {
        api: buildApiOptions(channel)
      });
      if (!videos || videos.length === 0) continue;

      const channelLastPub = channelBaseline(channel);

      if (isFirstTimeTracking(channel)) {
        // 首次追蹤：以最新影片的發布時間建立初始防線，不觸發下載。
        // 只看 videos[0]：若該筆未帶精確時間則不建立基準 —— 維持未初始化
        // 狀態，待下次能取得精確時間時再錨定。切勿以當下時間替代：那會把
        // 基準推至未來，使該時點之前發布的影片永久漏抓。
        // 刻意不套用「不越過未處理影片」那道守門：此情境本就不下載任何既有內容。
        applyChannelAnchor(channel, nextChannelBaseline([videos[0]], 0), now);
        continue;
      }

      // 本次未被實際處理的影片（直播狀態查詢失敗而無從判定）。
      // 時間錨點不得越過這些影片，否則它們日後即使可正常下載也永遠不會再被判定為新片
      // —— 排程直播的 publishedTime 是「建立時間」，在直播結束轉為存檔後並不會改變。
      //
      // 未命中關鍵字的影片**不列入**此集合：那是使用者明確要求永久略過的項目，
      // 錨點必須能越過，否則每輪都會重新比對整個清單。
      const unhandledVideoIds = new Set<string>();

      // 關鍵字篩選必須先於直播狀態驗證 —— 未命中的影片不得觸發任何直播查詢
      // 或額外的影片資訊擷取。
      const newVideos = selectNewVideos(videos, channelLastPub, tasks.value);
      const { matched, missed } = partitionByKeywords(newVideos, channelKeywords(channel));
      keywordFilteredCount += missed.length;

      // reverse() 使較舊的影片先進入佇列，較新者最後 unshift 而位於最前。
      // matched 為 partitionByKeywords 產生的新陣列，reverse 不影響 videos 的順序。
      const ordered = matched.reverse();

      // 兩段式：先一次解析整組候選的直播狀態，再走訪建立任務。
      // 交織在同一輪走訪中就無法批次 —— 單次請求可涵蓋 50 支、僅 1 unit。
      const liveStatuses = await DownloadService.resolveLiveStatuses(ordered, {
        api: buildApiOptions(channel)
      });

      for (const vid of ordered) {
        // 查不到一律視為 unknown —— 保守處置，阻擋錨點並於下輪重新評估
        const liveStatus = liveStatuses.get(vid.videoId) ?? 'unknown';
        if (liveStatus !== 'not_live') {
          // 兩種狀態的處置刻意不同：
          //
          // 'live'（直播中或排程未開播）—— 系統**已知**且明確不予下載，與未命中
          //   關鍵字的影片同列，錨點得以越過。以壓住錨點來表達「之後再看」，在
          //   每日建立排程直播的頻道（如新聞台）上會使錨點永久卡死：清單中永遠
          //   有未處理影片，每輪把錨點之後的所有影片重新判定為新片，僅靠佇列去重
          //   掩蓋，使用者清空佇列時即全部湧入。
          //
          // 'unknown'（查詢失敗而無從判定）—— 尚未確定，仍須阻擋錨點以便下輪
          //   重新評估。此狀態為暫時性，且影片離開候選視窗後即自然停止阻擋。
          if (liveStatus === 'unknown') {
            unhandledVideoIds.add(vid.videoId);
            console.log(`[自動追蹤] 直播狀態查詢失敗，暫不處理: ${vid.title}`);
          } else {
            console.log(`[自動追蹤] 跳過直播/首播影片（錨點得以越過）: ${vid.title}`);
          }
          continue;
        }

        // 優先插隊至佇列最前面第一位！
        tasks.value.unshift(buildChannelVideoTask(vid, channel, taskStore.nextTaskId()));
        newVideoCount++;
      }

      applyChannelAnchor(channel, nextChannelBaseline(videos, channelLastPub, unhandledVideoIds), now);
    } catch (err) {
      const blocked = trackingUnavailableStatusOf(err);
      if (blocked) {
        // 追蹤於本輪中途停擺：其餘頻道必然得到同一結果，中止整輪而不逐一白打。
        blockedMidRound = blocked;
        skippedChannelCount = enabledChannels.length - i;
        break;
      }

      failedCount++;
      const offline = isDeviceOfflineError(err);
      if (offline) offlineFailureCount++;
      console.warn(`檢查頻道 ${channel.title} 失敗:`, err);
      // 只記入日誌、不逐頻道彈提示 —— 迴圈結束後由總結提示統一告知。
      try {
        errorLog.value = appendErrorEntry(errorLog.value, {
          time: Date.now(),
          context: `檢查頻道「${channel.title}」`,
          message: (err as any)?.message || String(err)
        });
      } catch { /* 記錄失敗不得影響檢查流程 */ }

      if (offline) {
        // 裝置端網路層錯誤：這台裝置現在確定連不上網，剩餘頻道逐一嘗試也不會有不同結果。
        skippedChannelCount = enabledChannels.length - (i + 1);
        // 停在最後一個頻道等於本輪其實已跑完 —— 不是提早結束，不可宣稱有頻道未檢查。
        stoppedEarly = skippedChannelCount > 0;
        break;
      }
    }
  }

  monitorConfig.value.lastGlobalCheckTime = now;
  isCheckingChannels.value = false;
  // 進度 MUST 讓位給結果回饋，不得殘留而使使用者誤以為仍在進行
  checkProgress.value = { done: 0, total: 0, currentTitle: '' };
  uiNow.value = Date.now();

  // 本輪 API 停擺片段。金鑰無效優先於配額耗盡 —— 前者需使用者修正，
  // 後者只需等待重置。抑制生效後，續輪於進入迴圈前就被擋下，故此片段
  // 自然只出現一次，不會每輪或每頻道重複騷擾。
  const apiHint = apiKeyRejectedThisRound
    ? describeApiKeyRejected()
    : apiQuotaExhaustedThisRound
      ? describeApiQuotaExhausted()
      : '';

  // 全數失敗且全為裝置離線時，文案才指向連線問題；否則指向 API 擷取失敗。
  const allOffline = failedCount > 0 && offlineFailureCount === failedCount;

  if (blockedMidRound) {
    // 本輪中途停擺：其餘頻道未檢查。此分支優先於下方判斷 ——
    // failedCount 只計入實際跑過的頻道，硬套現有判斷會誤導使用者。
    notifiedBlockedStatus = blockedMidRound;
    // 走同一條「只記轉換」路徑 —— 否則配額於每輪中途耗盡時會每輪各寫一筆
    journalTrackingStatus(blockedMidRound);

    if (newVideoCount > 0) {
      showToast(`發現 ${newVideoCount} 部新片，已排隊下載。${describeKeywordFilteredSuffix(keywordFilteredCount)}（尚有 ${skippedChannelCount} 個頻道未檢查）${apiHint}`);
      processQueue();
    } else {
      showToast({
        message: `${describeTrackingBlocked(blockedMidRound)}（尚有 ${skippedChannelCount} 個頻道未檢查）`,
        duration: 6000,
        closeOnClick: true
      });
    }
  } else if (stoppedEarly) {
    // 提早停止優先於下方既有四分支：failedCount 只計入實際跑過的頻道，
    // 硬套現有判斷會誤入「部分失敗」分支，讓使用者誤以為被跳過的頻道也檢查過。
    try {
      errorLog.value = appendErrorEntry(errorLog.value, {
        time: Date.now(),
        context: '頻道檢查（提早結束）',
        message: describeEarlyStop(skippedChannelCount)
      });
    } catch { /* 記錄失敗不得影響檢查流程 */ }

    if (newVideoCount > 0) {
      showToast(`發現 ${newVideoCount} 部新片，已排隊下載。${describeKeywordFilteredSuffix(keywordFilteredCount)}（${describeEarlyStop(skippedChannelCount)}）${apiHint}`);
      processQueue();
    } else if (isManual) {
      const filteredHint = keywordFilteredCount > 0
        ? `${describeKeywordFilteredRound(keywordFilteredCount)}　`
        : '';
      showToast({
        message: `${filteredHint}${describeEarlyStop(skippedChannelCount)}${apiHint}`,
        duration: 5000,
        closeOnClick: true
      });
    }
  } else if (failedCount > 0 && failedCount >= enabledChannels.length) {
    // 全部失敗
    if (isManual) {
      // 逐頻道的原始錯誤已於迴圈中記入日誌，此處只做總結提示。
      showToast({
        message: `檢查失敗：${describeApiFetchFailure({ offline: allOffline })}${apiHint}`,
        duration: 5000,
        closeOnClick: true
      });
    }
  } else if (newVideoCount > 0 && failedCount > 0) {
    // 有新影片但部分失敗
    const failHint = `${failedCount} 個頻道${describeApiFetchFailure({ offline: allOffline, compact: true })}`;
    showToast(`發現 ${newVideoCount} 部新片，已排隊下載。${describeKeywordFilteredSuffix(keywordFilteredCount)}（${failHint}）${apiHint}`);
    processQueue();
  } else if (newVideoCount > 0) {
    // 全部成功且有新影片
    showToast(`發現 ${newVideoCount} 部新影片，已優先加入下載佇列。${describeKeywordFilteredSuffix(keywordFilteredCount)}${apiHint}`);
    processQueue();
  } else if (isManual && failedCount > 0) {
    // 沒新影片但部分失敗
    // K 大於零時 MUST NOT 顯示「目前沒有新影片」—— 那正是本能力要防止的假陽性
    const noNewHint = keywordFilteredCount > 0
      ? describeKeywordFilteredRound(keywordFilteredCount)
      : '已檢查完成，目前沒有新影片';
    showToast(`${noNewHint}（${failedCount} 個頻道${describeApiFetchFailure({ offline: allOffline, compact: true })}）${apiHint}`);
  } else if (isManual) {
    // 全部成功且沒新片。K 大於零代表「有新片但被自己的關鍵字篩掉」，
    // 與「真的沒有新片」是兩回事，MUST 以不同文案區分。
    showToast((keywordFilteredCount > 0
      ? describeKeywordFilteredRound(keywordFilteredCount)
      : '已檢查完成，目前沒有新影片') + apiHint);
  }
};

/**
 * 追蹤停擺時擋下模擬入口，回報並入帳一次。
 *
 * 模擬入口先前**沒有**這道前置檢查，於是停擺時 `simulateGlobalNewVideo` 會
 * 逐一走訪每個頻道、每個都拋出同一個停擺錯誤、每個都寫一筆日誌 ——
 * 20 個頻道就是同一秒 20 筆一模一樣的紀錄，把只保留 50 筆的日誌灌掉大半。
 * 那正是 `error-journal` 的「持續性狀況只記錄狀態轉換」要防的情形，
 * 只是先前只在自動檢查的路徑上實作，漏了這兩個入口。
 *
 * @returns 已停擺並已擋下時為 true
 */
const blockSimulationIfTrackingUnavailable = (): boolean => {
  uiNow.value = Date.now();
  const status = trackingStatus.value;
  if (status === 'ok') {
    // 正常時也要走一次入帳 —— 否則使用者若全程只按模擬測試，
    // 「已恢復」永遠不會被記錄，而規格要求「停了多久」須能自日誌讀出。
    journalTrackingStatus('ok');
    return false;
  }

  // 走與自動檢查同一條「只記轉換」路徑，故不會每按一次就多一筆
  journalTrackingStatus(status);
  closeToast();
  showToast({ message: describeTrackingBlocked(status), duration: 6000, closeOnClick: true });
  return true;
};

const simulateNewVideo = async (channel: MonitoredChannel) => {
  if (blockSimulationIfTrackingUnavailable()) return;
  showLoadingToast({ message: '正在模擬抓取最新影片...', forbidClick: true });
  try {
    const videos = await DownloadService.fetchChannelVideos(channel.channelId, {
      api: buildApiOptions(channel)
    });
    closeToast();
    if (!videos || videos.length === 0) {
      showToast('無法取得該頻道影片清單');
      return;
    }

    // 模擬會實際建立下載任務，若繞過關鍵字會讓使用者誤認正式排程也不受篩選控制。
    // 取最新的「命中」影片；無命中時顯示專用提示且不建立任何測試任務。
    const { matched, missed } = partitionByKeywords(videos, channelKeywords(channel));
    if (matched.length === 0) {
      showToast(describeChannelKeywordMiss(channel.title, missed.length));
      return;
    }

    const latestVideo = matched[0];
    const pubTimeStr = formatPublishTime(latestVideo.publishedTime) || formatPublishTime(Date.now());
    const testTitle = `[測試模擬] ${buildTaskDisplayTitle(latestVideo.title, channel.title, pubTimeStr)}`;

    const testTask: DownloadTask = {
      id: taskStore.nextTaskId(),
      type: 'file',
      isGroup: false,
      url: latestVideo.url,
      title: testTitle,
      rawTitle: `[測試模擬] ${latestVideo.title}`,
      publishTimeStr: pubTimeStr,
      channelPrefix: channel.title,
      status: 'pending',
      progress: 0,
      eta: '',
      line: '【測試模式】優先排隊下載中...',
      path: '',
      errorMsg: '',
      mediaUri: '',
      isAudio: false,
      subFolder: channel.title ? channel.title.replace(/[\/\\:*?"<>|]/g, '_') : ''
    };

    tasks.value.unshift(testTask); // 優先插隊至佇列最前面第一位！
    showToast(`已模擬新片，《${latestVideo.title}》已插隊至最前面。`);
    showChannelModal.value = false; // 關閉彈窗回到主介面直接看下載進度
    processQueue();
  } catch (e: any) {
    closeToast();
    reportError('測試抓取', e);
  }
};

const simulateGlobalNewVideo = async () => {
  const enabledChannels = monitoredChannels.value.filter(c => c.enabled);
  if (enabledChannels.length === 0) {
    showToast('請先新增並啟用至少一個追蹤頻道');
    return;
  }
  if (blockSimulationIfTrackingUnavailable()) return;

  showLoadingToast({ message: `正在抓取 ${enabledChannels.length} 個頻道最新 2 集影片...`, forbidClick: true });
  let totalAdded = 0;
  // 因關鍵字全數未命中而未建立任務的頻道數與影片數
  let keywordMissChannels = 0;
  let keywordMissVideos = 0;
  let simulationBlockedMidRound: ChannelTrackingStatus | '' = '';

  try {
    for (const channel of enabledChannels) {
      try {
        const videos = await DownloadService.fetchChannelVideos(channel.channelId, {
          api: buildApiOptions(channel)
        });
        if (!videos || videos.length === 0) continue;

        // 每頻道最多取最新 2 集「命中關鍵字」的影片；未命中者不建立測試任務
        const { matched, missed } = partitionByKeywords(videos, channelKeywords(channel));
        if (matched.length === 0) {
          keywordMissChannels++;
          keywordMissVideos += missed.length;
          continue;
        }
        const topVideos = matched.slice(0, 2);
        // 按時間正序反轉插入，讓最新的在最頂部
        for (const vid of topVideos.reverse()) {
          const pubTimeStr = formatPublishTime(vid.publishedTime) || formatPublishTime(Date.now());
          const taskTitle = `[測試模擬] ${buildTaskDisplayTitle(vid.title, channel.title, pubTimeStr)}`;

          const testTask: DownloadTask = {
            id: taskStore.nextTaskId(),
            type: 'file',
            isGroup: false,
            url: vid.url,
            title: taskTitle,
            rawTitle: `[測試模擬] ${vid.title}`,
            publishTimeStr: pubTimeStr,
            channelPrefix: channel.title,
            status: 'pending',
            progress: 0,
            eta: '',
            line: '【測試模式】優先排隊下載中...',
            path: '',
            errorMsg: '',
            mediaUri: '',
            isAudio: false,
            subFolder: channel.title ? channel.title.replace(/[\/\\:*?"<>|]/g, '_') : ''
          };
          tasks.value.unshift(testTask);
          totalAdded++;
        }
      } catch (err) {
        console.warn(`模擬抓取頻道 ${channel.title} 失敗:`, err);
        // 追蹤於迴圈中途停擺（例如配額在此時耗盡）：其餘頻道必然同一結果，
        // 中止整輪而不逐一入帳 —— 那是同一個持續性狀況，只記一次轉換。
        const blocked = trackingUnavailableStatusOf(err);
        if (blocked) {
          journalTrackingStatus(blocked);
          simulationBlockedMidRound = blocked;
          break;
        }
        // 迴圈中不逐一彈提示（結束後有總結），但仍須入帳 —— 否則使用者
        // 只看到「共 N 部」少於預期，卻查不到是哪個頻道失敗。
        journalOnly(`模擬抓取頻道「${channel.title}」`, err);
      }
    }


    closeToast();
    if (simulationBlockedMidRound && totalAdded === 0) {
      // 中途停擺且一部都沒加到：說出原因，而非誤導為「取不到影片」
      showToast({
        message: describeTrackingBlocked(simulationBlockedMidRound),
        duration: 6000,
        closeOnClick: true,
      });
    } else if (totalAdded > 0) {
      showToast(`已將各頻道最新影片（共 ${totalAdded} 部）插隊至最前面。`);
      showChannelModal.value = false;
      processQueue();
    } else if (keywordMissChannels > 0) {
      // 有取到影片但全被關鍵字篩掉 —— MUST NOT 混為「取不到影片」
      showToast(`已檢查 ${keywordMissChannels} 個頻道共 ${keywordMissVideos} 部影片，但都不符合關鍵字設定，未建立測試任務`);
    } else {
      showToast('未能取得任何頻道的影片');
    }
  } catch (e: any) {
    closeToast();
    reportError('模擬新片', e);
  }
};

const url = ref('');
const mp3Mode = storage.defineSetting('avd_mp3_mode', false);

/**
 * 解析進行中的對話框。
 *
 * 刻意不用 showLoadingToast：vant 的 `forbidClick` 會把
 * `van-toast--unclickable` 加在 document.body 上，而該 class 的 CSS 是
 * `.van-toast--unclickable * { pointer-events: none }` —— 對 body 的所有
 * 後代關閉指標事件，**包含 toast 自己**。故 forbidClick 與 closeOnClick
 * 互斥，Toast 上做不出「擋住頁面但自己可點」的取消途徑。
 *
 * 改用只帶「取消」鈕的對話框：遮罩照樣擋住頁面，取消是明確的按鈕而非
 * 猜測性的點擊，也不會被誤觸。
 */
const showParsingModal = ref(false);
const parsingMessage = ref('');
/** 由目前進行中的解析註冊；對話框的取消鈕透過它回呼。 */
let parseCancelHandler: (() => void) | null = null;

const openParsingModal = (message: string, onCancel: () => void) => {
  parsingMessage.value = message;
  parseCancelHandler = onCancel;
  showParsingModal.value = true;
};

const closeParsingModal = () => {
  showParsingModal.value = false;
  parseCancelHandler = null;
};

const onParsingCancel = () => {
  const handler = parseCancelHandler;
  parseCancelHandler = null;
  handler?.();
};

/** 錯誤日誌：讓失敗訊息在提示消失後仍可回看與複製。 */
const errorLog = storage.defineSetting<ErrorEntry[]>('avd_error_log', []);
const showErrorLogModal = ref(false);

// ---- 分享下載連結（auto-update 規格「分享最新版 APK 下載連結」，僅 Android）----
const showShareDownloadModal = ref(false);
const shareDownloadLoading = ref(false);
/** 向 GitHub 查到的最新 APK；查不到為 null，QR code 退回發布頁 */
const shareLatestApk = ref<LatestApk | null>(null);

const shareDownloadUrl = computed(() => shareLatestApk.value?.url ?? LATEST_RELEASE_URL);
const shareDownloadHint = computed(() => {
  if (shareDownloadLoading.value) return '正在向 GitHub 查詢最新版…';
  if (shareLatestApk.value) {
    const v = shareLatestApk.value.version ? ` v${shareLatestApk.value.version}` : '';
    return `用手機相機掃描，直接下載最新版${v} 的 Android 安裝檔（${shareLatestApk.value.name}）。`;
  }
  return '目前連不上 GitHub，這個 QR code 開的是最新版本頁面，進去後點 AVD_*.apk 下載。';
});

/** 每次開啟都重查：上次查到的可能已經不是最新版 */
const openShareDownload = async () => {
  showShareDownloadModal.value = true;
  shareDownloadLoading.value = true;
  try {
    shareLatestApk.value = await UpdateService.fetchLatestApk(5000);
  } finally {
    shareDownloadLoading.value = false;
  }
};

/** 「複製連結」不關閉對話框（對方可能還在掃）；「關閉」才關。 */
const onShareDownloadClose = async (action: string): Promise<boolean> => {
  if (action !== 'confirm') return true;
  try {
    await navigator.clipboard.writeText(shareDownloadUrl.value);
    showToast('已複製下載連結');
  } catch (e) {
    reportError('分享下載連結', e);
    showToast('複製失敗，請直接抄寫下方網址');
  }
  return false;
};
const displayedErrorLog = computed(() => sortedForDisplay(errorLog.value));

/**
 * 錯誤的單一回報入口：同時寫入日誌並顯示提示。
 *
 * 刻意合為一個函式而非分別呼叫 —— 分開必然會漏，單一入口讓
 * 「提示了就一定有紀錄」成為結構保證而非紀律要求。
 *
 * 提示延長至 5 秒並可點擊關閉；讀不完的部分由日誌承接。
 */
/**
 * @param atTime 事件**實際發生**的時間。預設為現在；早報鬧鐘的失敗是在背景發生、
 *               到下次開啟應用程式才取回來寫入的，用寫入時間會讓紀錄對不上事實。
 */
const reportError = (context: string, error: unknown, atTime?: number) => {
  const message = (error as any)?.message || String(error);
  try {
    errorLog.value = appendErrorEntry(errorLog.value, { time: atTime ?? Date.now(), context, message });
  } catch (e) {
    // 記錄失敗絕不可讓原本的錯誤處理更糟 —— 這裡本來就已經在錯誤路徑上了。
    console.error('寫入錯誤日誌失敗', e);
  }
  // 限流是暫時性的，原始訊息（一長串 HTTP Error 429...）只會讓使用者
  // 以為程式壞了。改寫只發生在呈現層 —— 日誌留的仍是原文。
  const shown = shouldBackoff(message)
    ? `${context}：${describeRateLimit(message)}`
    : `${context}失敗: ${message}`;
  showToast({ message: shown, duration: 5000, closeOnClick: true });
};

const copyErrorLog = async () => {
  try {
    await navigator.clipboard.writeText(formatErrorLog(errorLog.value));
    showToast('已複製錯誤紀錄');
  } catch (e) {
    // 靜默失敗會讓使用者以為複製成功、貼出空白，比直接說失敗更糟。
    showToast({ message: '複製失敗，此裝置可能不允許存取剪貼簿', duration: 5000, closeOnClick: true });
  }
};

/** 「複製全部」不應順手關掉對話框 —— 使用者往往要複製後再看一眼。 */
const onErrorLogClose = async (action: string) => {
  if (action === 'confirm') {
    await copyErrorLog();
    return false;
  }
  return true;
};

const clearErrorLog = () => {
  errorLog.value = [];
  showToast('已清空錯誤紀錄');
};

/** 各來源的解析進度：key 為 parseProgressKey 正規化後的來源鍵。 */
const parseProgress = storage.defineSetting<Record<string, ParseProgress>>('avd_parse_progress', {});

const wifiSsid = storage.defineSetting('avd_wifi_ssid', '');
const wifiPassword = storage.defineSetting('avd_wifi_pwd', '');
const showWifiModal = ref(false);
const showSettingsModal = ref(false);

const ytDlpVersion = ref('讀取中...');
const ytDlpLastUpdate = ref(localStorage.getItem('yt_dlp_last_update_check') || '尚未更新');

const fetchYtDlpInfo = async () => {
  ytDlpVersion.value = await DownloadService.getYtDlpVersion();
  ytDlpLastUpdate.value = localStorage.getItem('yt_dlp_last_update_check') || '尚未更新';
};

watch(showSettingsModal, async (val) => {
  if (val) {
    await fetchYtDlpInfo();
  }
});

const handleManualUpdateYtDlp = async () => {
  showLoadingToast({
    message: '正在更新 yt-dlp...',
    forbidClick: true,
    duration: 0
  });
  try {
    await DownloadService.updateYtDlp();
    const today = new Date().toISOString().split('T')[0];
    localStorage.setItem('yt_dlp_last_update_check', today);
    await fetchYtDlpInfo();
    closeToast();
    showToast('yt-dlp 更新成功');
  } catch (err: any) {
    closeToast();
    reportError('yt-dlp 更新', err);
  }
};

const confirmDeleteAll = storage.defineSetting('avd_confirm_delete_all', true);
const confirmDeleteSingle = storage.defineSetting('avd_confirm_delete_single', true);
const confirmClearAll = storage.defineSetting('avd_confirm_clear_all', true);
const confirmClearSingle = storage.defineSetting('avd_confirm_clear_single', true);
const testModeEnabled = storage.defineSetting('avd_test_mode_enabled', false);

// ---- 車機藍牙（OpenSpec car-bluetooth-connect）----
//
// 與鬧鐘相同**沒有** defineSetting：選定的車機由 Android 原生端持有（鬧鐘響起前要在
// WebView 未執行時讀到），前端每次開設定都經插件回去讀、變更時寫回並以回傳值覆蓋。

const carBt = ref<CarBluetoothState | null>(null);
/** 讀寫設定中（選擇、清除）。 */
const carBtBusy = ref(false);
/** 「立即連線」進行中：原生端最多等 10 秒，按鈕要顯示 loading 而不是像沒反應。 */
const carBtConnecting = ref(false);
const carBtPickerVisible = ref(false);
/** 選擇清單的來源，已依車用→音訊→其餘排序；@select 以 index 對回來。 */
const carBtBonded = ref<BondedDevice[]>([]);
const carBtStatusText = computed(() => describeCarBluetoothStatus(carBt.value));
const carBtAutoTapText = computed(() => describeCarAutoTap(carBt.value));
const carBtPickerActions = computed(() => carBtBonded.value.map((d) => ({
  name: d.name,
  subname: describeBondedKind(d.kind) || d.address,
})));

// ---- 背景自動更新（OpenSpec app-auto-update）----
// 檢查、下載、安裝都在原生端；這裡只有設定頁的開關與上次檢查說明。

const autoUpdateSettings = ref<AutoUpdateSettings | null>(null);

const loadAutoUpdate = async () => {
  if (isTauri()) return;
  try {
    autoUpdateSettings.value = await getAutoUpdateSettings();
  } catch (e) {
    console.error('[appUpdate] 讀取設定失敗', e);
  }
};

const onAutoUpdateToggle = async (value: boolean) => {
  try {
    autoUpdateSettings.value = await setAutoUpdate(value);
  } catch (e) {
    console.error('[appUpdate] 儲存設定失敗', e);
    showToast('背景自動更新設定儲存失敗');
  }
};

// ---- 手錶通知（OpenSpec watch-notify）----
// 開關由原生端持有（鬧鐘、車機、定時問電視都在 WebView 之外發生），每次開設定都重讀。

const watchSettings = ref<WatchNotifySettings | null>(null);
const watchBusy = ref(false);
/** 測試通知的結果一行；沒有按過測試時為空。 */
const watchTestText = ref('');

const loadWatchNotify = async () => {
  if (isTauri()) return;
  watchTestText.value = '';
  try {
    watchSettings.value = await getWatchNotifySettings();
  } catch (e) {
    console.error('[watchNotify] 讀取設定失敗', e);
  }
};

const onWatchToggle = async (key: 'enabled' | WatchCategory, value: boolean) => {
  try {
    watchSettings.value = await setWatchNotifySettings({ [key]: value });
  } catch (e) {
    console.error('[watchNotify] 儲存設定失敗', e);
    showToast('手錶通知設定儲存失敗');
  }
};

const onWatchTest = async () => {
  if (watchBusy.value) return;
  watchBusy.value = true;
  try {
    const r = await testWatchNotify();
    watchSettings.value = r.settings;
    const sent = r.posted ? '已發出測試通知' : '沒有發出：AVD 的通知被關閉了，請到系統設定開啟';
    watchTestText.value = r.tv ? `${sent}；${r.tv}` : sent;
  } catch (e) {
    console.error('[watchNotify] 測試失敗', e);
    watchTestText.value = '測試失敗';
  } finally {
    watchBusy.value = false;
  }
};

const loadCarBluetooth = async () => {
  if (isTauri()) return;
  try {
    carBt.value = await CarBluetoothService.getState();
  } catch (e) {
    console.error('[carBluetooth] 讀取狀態失敗', e);
  }
};

/** 列出已配對裝置讓使用者挑；原生端會在需要時先要藍牙權限，拒絕即丟錯。 */
const onCarBtPick = async () => {
  if (carBtBusy.value) return;
  carBtBusy.value = true;
  try {
    const r = await CarBluetoothService.listBonded();
    if (!r.adapterOn) {
      showToast('手機的藍牙是關閉的，請先開啟');
      return;
    }
    carBtBonded.value = sortBondedDevices(r.devices);
    if (!carBtBonded.value.length) {
      showToast('沒有已配對的藍牙裝置，請先在系統設定與車機配對');
      return;
    }
    carBtPickerVisible.value = true;
  } catch (e) {
    reportError('車機藍牙', e);
  } finally {
    carBtBusy.value = false;
  }
};

const onCarBtSelect = async (index: number) => {
  const picked = carBtBonded.value[index];
  if (!picked) return;
  carBtBusy.value = true;
  try {
    carBt.value = await CarBluetoothService.setDevice({ address: picked.address, name: picked.name });
  } catch (e) {
    reportError('車機藍牙', e);
  } finally {
    carBtBusy.value = false;
  }
};

const onCarBtClear = async () => {
  carBtBusy.value = true;
  try {
    carBt.value = await CarBluetoothService.setDevice(null);
  } catch (e) {
    reportError('車機藍牙', e);
  } finally {
    carBtBusy.value = false;
  }
};

/** 盡力連線；車機沒回應或藍牙關著就直接開系統藍牙設定，讓使用者點一下 —— 不假裝已連上。 */
const onCarBtConnect = async () => {
  if (carBtConnecting.value) return;
  carBtConnecting.value = true;
  try {
    const r = await CarBluetoothService.connect();
    showToast(r.message);
    if (needsSettingsFallback(r.outcome)) await CarBluetoothService.openSettings();
  } catch (e) {
    reportError('車機藍牙', e);
  } finally {
    carBtConnecting.value = false;
    await loadCarBluetooth();
  }
};

// ---- 車機連線排程 ----
//
// 同樣由原生端持有（時間到時 WebView 未必在執行）；整包寫回，以回傳值覆蓋本地狀態。

const carSchedule = ref<CarScheduleState | null>(null);
const carScheduleBusy = ref(false);
const showCarScheduleTimePicker = ref(false);
const carScheduleTimePickerFor = ref<string | null>(null);
const carScheduleTimeDraft = ref<string[]>(['07', '30']);
const carScheduleSorted = computed(() => sortCarSchedule(carSchedule.value?.entries ?? []));
const carScheduleNextText = computed(() => describeCarScheduleStatus(carSchedule.value));
/** 目前改的是開始還是結束時刻 */
const carScheduleTimePickerField = ref<'start' | 'end'>('start');

const loadCarSchedule = async () => {
  if (isTauri()) return;
  try {
    carSchedule.value = await CarBluetoothService.getSchedule();
  } catch (e) {
    console.error('[carBluetooth] 讀取連線排程失敗', e);
  }
};

const persistCarSchedule = async (entries: CarScheduleEntry[]) => {
  carScheduleBusy.value = true;
  try {
    carSchedule.value = await CarBluetoothService.setSchedule(entries);
  } catch (e) {
    reportError('車機藍牙', e);
    await loadCarSchedule();
  } finally {
    carScheduleBusy.value = false;
  }
};

const updateCarSchedule = (id: string, patch: Partial<CarScheduleEntry>) => {
  const entries = (carSchedule.value?.entries ?? []).map((e) => (e.id === id ? { ...e, ...patch } : e));
  void persistCarSchedule(entries);
};

const addCarSchedule = () => {
  const entries = carSchedule.value?.entries ?? [];
  if (entries.length >= MAX_CAR_SCHEDULE_ENTRIES) return;
  void persistCarSchedule([...entries, newCarScheduleEntry()]);
};

const removeCarSchedule = (id: string) => {
  void persistCarSchedule((carSchedule.value?.entries ?? []).filter((e) => e.id !== id));
};

const onCarScheduleWeekday = (id: string, day: number) => {
  const target = carSchedule.value?.entries.find((e) => e.id === id);
  if (!target) return;
  updateCarSchedule(id, { weekdays: toggleWeekday(target.weekdays, day) });
};

const openCarScheduleTimePicker = (entry: CarScheduleEntry, field: 'start' | 'end') => {
  carScheduleTimePickerFor.value = entry.id;
  carScheduleTimePickerField.value = field;
  carScheduleTimeDraft.value = (field === 'end' ? entry.endTime : entry.time).split(':');
  showCarScheduleTimePicker.value = true;
};

const onCarScheduleTimeConfirm = () => {
  const id = carScheduleTimePickerFor.value;
  const result = validateTime(`${carScheduleTimeDraft.value[0]}:${carScheduleTimeDraft.value[1]}`);
  showCarScheduleTimePicker.value = false;
  if (!id) return;
  if (!result.ok) {
    showToast(result.reason);
    return;
  }
  const target = carSchedule.value?.entries.find((e) => e.id === id);
  if (!target) return;
  const isEnd = carScheduleTimePickerField.value === 'end';
  const start = isEnd ? target.time : result.time;
  const end = isEnd ? result.time : target.endTime;
  const window = validateCarWindow(start, end);
  if (!window.ok) {
    showToast(window.reason);
    return;
  }
  updateCarSchedule(id, isEnd ? { endTime: result.time } : { time: result.time });
};

/** 前往系統無障礙設定開啟「自動點選車機」；回到 App 時 appStateChange 會重讀狀態。 */
const onCarBtAutoTapSettings = async () => {
  try {
    await CarBluetoothService.openAutoTapSettings();
  } catch (e) {
    reportError('車機藍牙', e);
  }
};

/** 主畫面的「連線車機」鈕：尚未選車機時提示去設定，已選則盡力連線。 */
const onCarBtMainButton = async () => {
  if (!carBt.value?.device) {
    showToast('請先在偏好設定的「車機藍牙」選擇車機');
    return;
  }
  await onCarBtConnect();
};

// ---- 廣播鬧鐘 ----
//
// 注意這裡**沒有** defineSetting：鬧鐘設定的權威來源在 Android 原生端
// （config-persistence 規格的「原生端為權威來源的設定」）。鬧鐘必須在 WebView
// 未執行時響，而前端的儲存埠此時讀不到，故前端不保有可獨立寫入的副本 ——
// 開啟設定時自插件讀，變更時整包寫回。

const RADIO_WEEKDAY_LABEL = ['日', '一', '二', '三', '四', '五', '六'];
/** 介面上的星期順序：週一起算、週日放最後，符合台灣的閱讀習慣 */
// ---- NFC 讀卡機（design.md D3／D4／D6）----
//
// Reader Mode 的開關跟著彈窗走：開就啟用、關就停用；原生端在 App 回到前景時
// 依「前端是否仍要求感應」自行復原，前端不必重送。

const showNfcReader = ref(false);
const showRecordings = ref(false);
const openRecordings = () => {
  showRecordings.value = true;
  void androidRec.loadRecordings();
};

/** 投螢幕（screen-mirror-hotspot）：狀態由原生推送；沒在投放時按下就開始，投放中按下就停止。 */
const mirrorStatus = ref<MirrorStatus>({ ...IDLE_MIRROR_STATUS });
const mirrorText = computed(() => describeMirrorStatus(mirrorStatus.value));
let mirrorHandle: { remove: () => Promise<void> } | null = null;
/** 投螢幕時手機靜音（screen-mirror-av-sync D5）：存在 localStorage，預設開。 */
const mirrorMutePhone = ref(parseMutePhonePref(localStorage.getItem(MUTE_PHONE_KEY)));
watch(mirrorMutePhone, (mute) => {
  localStorage.setItem(MUTE_PHONE_KEY, serializeMutePhonePref(mute));
  if (mirrorStatus.value.active) {
    setScreenMirrorMutePhone(mute).catch((e: any) => reportError('投螢幕手機靜音', e?.message || String(e)));
  }
});
/** 投螢幕時手機調暗（screen-mirror-dim）：存在 localStorage，預設關；第一次開啟需允許「修改系統設定」。 */
const mirrorDimPhone = ref(parseDimPhonePref(localStorage.getItem(DIM_PHONE_KEY)));
watch(mirrorDimPhone, async (dim) => {
  localStorage.setItem(DIM_PHONE_KEY, serializeMutePhonePref(dim));
  if (!mirrorStatus.value.active) return;
  try {
    if (await setScreenMirrorDimPhone(dim)) {
      showToast('請在系統設定開啟 AVD 的「修改系統設定」，回到 AVD 後就會調暗');
    }
  } catch (e: any) {
    reportError('投螢幕手機調暗', e?.message || String(e));
  }
});
const toggleScreenMirror = async () => {
  try {
    if (mirrorStatus.value.active) {
      await stopScreenMirror();
    } else {
      await startScreenMirror(rememberedTv.value?.host, mirrorMutePhone.value, mirrorDimPhone.value);
      showToast('開始投螢幕：請在電視上開啟「AVD 鏡頭接收」');
    }
  } catch (e: any) {
    // 使用者在系統視窗按取消：不算錯誤
    if (e?.code === 'DENIED') return;
    reportError('投螢幕', e?.message || String(e));
  }
};
onMounted(async () => {
  if (!androidRec.supported) return;
  try {
    mirrorHandle = await onScreenMirrorStatus(s => { mirrorStatus.value = s; });
    mirrorStatus.value = await getScreenMirrorStatus();
  } catch {
    // 舊版原生沒有這個外掛：不顯示狀態
  }
});
onUnmounted(() => {
  void mirrorHandle?.remove();
});

/** 即時鏡頭：開啟原生畫面，關閉後若有新錄影檔就提示，清單開著時重新整理。 */
const startLiveCamera = async () => {
  try {
    const result = await openLiveCamera(rememberedTv.value?.host);
    const message = liveCameraClosedMessage(result);
    if (message) showToast(message);
    if (result.savedCount > 0 && showRecordings.value) void androidRec.loadRecordings();
  } catch (e: any) {
    reportError('即時鏡頭', e?.message || String(e));
  }
};
const nfcStatus = ref<NfcStatus>({ supported: false, enabled: false });
/** 目前顯示的卡號；純瞬時狀態，清除歷史不影響它（規格「清除歷史」的 MAY） */
const nfcCurrentUid = ref('');
const nfcCurrentLength = ref(0);
const nfcLengthHint = computed(() => describeUidLength(nfcCurrentLength.value));
let nfcTagHandle: PluginListenerHandle | null = null;
let nfcStateHandle: PluginListenerHandle | null = null;

const removeNfcListeners = async () => {
  const handles = [nfcTagHandle, nfcStateHandle];
  nfcTagHandle = null;
  nfcStateHandle = null;
  for (const handle of handles) {
    try {
      await handle?.remove();
    } catch (e) {
      console.warn('[NFC] remove listener failed', e);
    }
  }
};

const beginNfcReading = async () => {
  try {
    nfcStatus.value = await getNfcStatus();
    await removeNfcListeners();
    nfcTagHandle = await onNfcTag((event) => {
      if (!event.uidHex) return;
      nfcCurrentUid.value = event.uidHex;
      nfcCurrentLength.value = event.uidLength;
      nfcHistory.value = appendNfcHistory(nfcHistory.value, event.uidHex, Date.now());
    });
    nfcStateHandle = await onNfcState((status) => {
      nfcStatus.value = status;
    });
    // 有硬體就要求感應：NFC 目前關閉也照送，使用者去設定開啟後回來，原生端會在 resume 時啟用。
    if (nfcStatus.value.supported) {
      await startNfcScan();
    }
  } catch (e) {
    console.error('[NFC] start failed', e);
    showToast('無法啟動 NFC 讀卡');
  }
};

const endNfcReading = async () => {
  await removeNfcListeners();
  try {
    await stopNfcScan();
  } catch (e) {
    console.warn('[NFC] stop failed', e);
  }
};

watch(showNfcReader, (open) => {
  if (isTauri()) return;
  if (open) {
    beginNfcReading();
  } else {
    endNfcReading();
  }
});

onUnmounted(() => {
  if (showNfcReader.value && !isTauri()) {
    endNfcReading();
  }
});

const copyNfcUid = async () => {
  if (!nfcCurrentUid.value) return;
  try {
    await navigator.clipboard.writeText(nfcCurrentUid.value);
    showToast('已複製');
  } catch (e) {
    console.error('[NFC] copy failed', e);
    showToast('複製失敗');
  }
};

const openNfcSettings = async () => {
  try {
    await openNfcSystemSettings();
  } catch (e) {
    console.warn('[NFC] open settings failed', e);
    showToast('此裝置沒有 NFC 設定頁');
  }
};

const clearNfcHistory = () => {
  nfcHistory.value = [];
};

const RADIO_WEEKDAY_ORDER = [1, 2, 3, 4, 5, 6, 0];

const radioAlarm = ref<RadioAlarmConfig>({ schemaVersion: 2, alarms: [], channels: [], volumePercent: 100, fugleApiKey: '', ttsVoice: '', ttsSpeechRate: 1 });
const radioStatus = ref<RadioAlarmStatus | null>(null);
const radioAlarmBusy = ref(false);
/** 目前展開的鬧鐘卡片；純介面狀態，不持久化，預設全部收合 */
const radioExpandedId = ref<string | null>(null);
const radioAdvanced = ref(false);
const showRadioTimePicker = ref(false);
/** 正在修改時刻的鬧鐘 id */
const radioTimePickerFor = ref<string | null>(null);
const radioTimeDraft = ref<string[]>(['06', '00']);
/** 讓「測試鬧鐘」的相對敘述在對話框開著時不會過期 */
const radioNow = ref(new Date());

const radioPlayingLabel = computed(() => describePlaybackState(radioStatus.value, radioAlarm.value.channels));
const radioRegistrationWarning = computed(() => registrationWarning(radioAlarm.value, radioStatus.value));
const radioSelfTestText = computed(() => describeSelfTest(radioStatus.value, radioNow.value));
const radioLastFailure = computed(() => lastFailureText(radioStatus.value));
const radioWarnings = computed(() => permissionWarnings(radioStatus.value));

const loadRadioAlarm = async () => {
  if (isTauri()) return;
  try {
    radioAlarm.value = await RadioAlarmService.getConfig();
    radioStatus.value = await RadioAlarmService.getStatus();
    radioNow.value = new Date();
  } catch (e) {
    reportError('廣播鬧鐘', e);
  }
};

const refreshRadioStatus = async () => {
  if (isTauri()) return;
  try {
    radioStatus.value = await RadioAlarmService.getStatus();
    radioNow.value = new Date();
  } catch (e) {
    console.error('[radioAlarm] 讀取狀態失敗', e);
  }
};

/**
 * 設定開著時輪詢狀態。播放在服務裡進行，前端不會被通知；少了輪詢，播完後直播鍵
 * 會一直停在「停止」。只在對話框開著時跑，關掉即停 —— 這不是背景工作。
 */
let radioStatusTimer: ReturnType<typeof setInterval> | null = null;

const startRadioStatusPolling = () => {
  if (isTauri() || radioStatusTimer !== null) return;
  radioStatusTimer = setInterval(() => { void refreshRadioStatus(); }, 3000);
};

const stopRadioStatusPolling = () => {
  if (radioStatusTimer === null) return;
  clearInterval(radioStatusTimer);
  radioStatusTimer = null;
};

/** 整包寫回並以回傳值覆蓋本地狀態 —— 原生端會過濾不合法內容，介面要看到過濾後的結果 */
const persistRadioAlarm = async (next: RadioAlarmConfig) => {
  radioAlarmBusy.value = true;
  try {
    radioAlarm.value = await RadioAlarmService.setConfig(next);
    radioStatus.value = await RadioAlarmService.getStatus();
    radioNow.value = new Date();
  } catch (e) {
    reportError('廣播鬧鐘', e);
    await loadRadioAlarm();
  } finally {
    radioAlarmBusy.value = false;
  }
};

const updateRadioAlarm = (id: string, patch: Partial<RadioAlarm>) => {
  const alarms = radioAlarm.value.alarms.map((a) => (a.id === id ? { ...a, ...patch } : a));
  void persistRadioAlarm({ ...radioAlarm.value, alarms });
};

const toggleRadioExpanded = (id: string) => {
  radioExpandedId.value = radioExpandedId.value === id ? null : id;
};

/** 新增鬧鐘：預設值 06:00／每天／第一個內建頻道／30 分，直接展開讓使用者改 */
const addRadioAlarm = async () => {
  const isFirst = radioAlarm.value.alarms.length === 0;
  const created = newAlarm(radioAlarm.value.channels);
  await persistRadioAlarm({ ...radioAlarm.value, alarms: [...radioAlarm.value.alarms, created] });
  radioExpandedId.value = created.id;

  if (!isFirst) return;

  // 首次新增才請求權限。通知權限缺了不會讓播放失敗（失去的是停止按鈕），不阻擋流程
  try {
    await RadioAlarmService.requestNotificationPermission();
  } catch (e) {
    reportError('廣播鬧鐘', e);
  }
  await refreshRadioStatus();

  if (radioStatus.value && !radioStatus.value.exactAlarmAllowed) {
    showDialog({
      title: '需要允許精確鬧鐘',
      message: '系統目前不允許本程式登錄精確鬧鐘，時間到可能不會響。要前往系統設定開啟嗎？',
      showCancelButton: true,
    }).then(() => RadioAlarmService.openExactAlarmSettings()).catch(() => {});
  }
};

const onRadioAlarmToggle = (id: string, enabled: boolean) => updateRadioAlarm(id, { enabled });

/** 取消最後一天會被 toggleWeekday 拒絕（回傳原遮罩）；此時以提示說明，不靜默 */
const onRadioWeekdayToggle = (id: string, day: number) => {
  const target = radioAlarm.value.alarms.find((a) => a.id === id);
  if (!target) return;
  const next = toggleWeekday(target.weekdays, day);
  if (next === target.weekdays) {
    if (hasWeekday(target.weekdays, day)) showToast('至少要保留一天');
    return;
  }
  updateRadioAlarm(id, { weekdays: next });
};

const onRadioAlarmChannel = (id: string, channelId: string) => updateRadioAlarm(id, { channelId });

const onRadioDurationChange = (id: string, value: number | string) => {
  const durationMin = clampDuration(Number(value));
  const target = radioAlarm.value.alarms.find((a) => a.id === id);
  if (!target || target.durationMin === durationMin) return;
  updateRadioAlarm(id, { durationMin });
};

const openRadioTimePicker = (alarm: RadioAlarm) => {
  radioTimePickerFor.value = alarm.id;
  radioTimeDraft.value = alarm.time.split(':');
  showRadioTimePicker.value = true;
};

const onRadioTimeConfirm = () => {
  const id = radioTimePickerFor.value;
  const result = validateTime(`${radioTimeDraft.value[0]}:${radioTimeDraft.value[1]}`);
  showRadioTimePicker.value = false;
  if (!id) return;
  if (!result.ok) {
    showToast(result.reason);
    return;
  }
  updateRadioAlarm(id, { time: result.time });
};

const removeRadioAlarm = (id: string) => {
  if (radioExpandedId.value === id) radioExpandedId.value = null;
  const alarms = radioAlarm.value.alarms.filter((a) => a.id !== id);
  void persistRadioAlarm({ ...radioAlarm.value, alarms });
};

// ---- 本地檔案頻道（design.md D15）----

/** 明細對話框正在看的頻道 id；純介面狀態 */
const radioChannelDetailId = ref<string | null>(null);
const showRadioChannelDetail = ref(false);
/** 選檔與複製進行中：複製影片檔可能要幾十秒，按鈕要看得出在忙 */
const radioPickBusy = ref(false);
/** 明細中的頻道名稱草稿；失焦或 Enter 才寫回 */
const radioChannelNameDraft = ref('');

/** 明細對話框的頻道；本地檔案與股票報價頻道有明細可看，直播頻道沒有 */
const radioChannelDetail = computed(() => {
  const found = radioAlarm.value.channels.find((c) => c.id === radioChannelDetailId.value);
  return found && (isFileChannel(found) || isStockChannel(found)) ? found : null;
});
const radioFileDetail = computed(() => (radioChannelDetail.value && isFileChannel(radioChannelDetail.value) ? radioChannelDetail.value : null));
const radioStockDetail = computed(() => (radioChannelDetail.value && isStockChannel(radioChannelDetail.value) ? radioChannelDetail.value : null));

const openRadioChannelDetail = (id: string) => {
  const target = radioAlarm.value.channels.find((c) => c.id === id);
  if (!target || !(isFileChannel(target) || isStockChannel(target))) return;
  radioChannelDetailId.value = id;
  radioChannelNameDraft.value = target.name;
  radioFugleKeyDraft.value = radioAlarm.value.fugleApiKey;
  radioStockSymbolDraft.value = '';
  showRadioChannelDetail.value = true;
  // 股票頻道：背景先抓聲音清單，按鈕上才能顯示目前聲音的名稱而非只是「已選定」
  if (isStockChannel(target) && radioVoices.value.length === 0 && !radioVoicesBusy.value) {
    RadioAlarmService.listTtsVoices().then((r) => { radioVoices.value = r.voices; }).catch(() => {});
  }
};

// ---- 股票報價頻道（design.md D16）----

const radioFugleKeyDraft = ref('');
const radioStockSymbolDraft = ref('');
const radioStockLookupBusy = ref(false);

/** 先建一個空的股票頻道再開明細：股票與金鑰在明細裡加。空頻道觸發時會念「尚未加入任何股票」。 */
const addRadioStockChannel = async () => {
  if (isTauri()) return;
  const id = `stock${Date.now()}`;
  const channel: RadioChannel = { id, name: DEFAULT_STOCK_CHANNEL_NAME, kind: 'stock', source: '', stocks: [], pauseSeconds: DEFAULT_STOCK_PAUSE_SECONDS, roundPauseSeconds: DEFAULT_STOCK_PAUSE_SECONDS };
  await persistRadioAlarm({ ...radioAlarm.value, channels: [...radioAlarm.value.channels, channel] });
  if (radioAlarm.value.channels.some((c) => c.id === id)) openRadioChannelDetail(id);
};

const saveFugleApiKey = () => {
  const key = radioFugleKeyDraft.value.trim();
  if (key === radioAlarm.value.fugleApiKey) return;
  void persistRadioAlarm({ ...radioAlarm.value, fugleApiKey: key });
};

// ---- 富果金鑰 QR code（openspec change fugle-key-qrcode）----
// 讓另一台裝置（例如跑「Claude 額度」看板的舊手機）用掃一掃取得金鑰；本機產生、不經網路，
// 不在畫面上顯示金鑰全文，60 秒後自動關閉。

const FUGLE_QR_SECONDS = 60;
const showFugleKeyQr = ref(false);
const fugleKeyQrValue = ref('');
const fugleKeyQrRemaining = ref(0);
let fugleKeyQrTimer: ReturnType<typeof setInterval> | null = null;

const closeFugleKeyQr = () => {
  if (fugleKeyQrTimer) clearInterval(fugleKeyQrTimer);
  fugleKeyQrTimer = null;
  showFugleKeyQr.value = false;
  fugleKeyQrValue.value = '';
};

const openFugleKeyQr = () => {
  saveFugleApiKey();
  const key = radioFugleKeyDraft.value.trim() || radioAlarm.value.fugleApiKey;
  if (!key) {
    showToast('請先填寫富果 API 金鑰');
    return;
  }
  fugleKeyQrValue.value = key;
  fugleKeyQrRemaining.value = FUGLE_QR_SECONDS;
  showFugleKeyQr.value = true;
  if (fugleKeyQrTimer) clearInterval(fugleKeyQrTimer);
  fugleKeyQrTimer = setInterval(() => {
    fugleKeyQrRemaining.value -= 1;
    if (fugleKeyQrRemaining.value <= 0) closeFugleKeyQr();
  }, 1000);
};

// 以任何方式關閉對話框（按鈕、點背景）都停止倒數並清掉金鑰
watch(showFugleKeyQr, (open) => {
  if (!open && fugleKeyQrTimer) closeFugleKeyQr();
});

onUnmounted(() => {
  if (fugleKeyQrTimer) clearInterval(fugleKeyQrTimer);
});

/** 以名稱搜尋到多筆時的候選；使用者從 action sheet 挑一筆 */
const radioStockMatches = ref<RadioStockItem[]>([]);
const showRadioStockPicker = ref(false);
const radioStockPickerFor = ref<string | null>(null);
const radioStockPickerActions = computed(() => radioStockMatches.value.map((m) => ({ name: describeStock(m), symbol: m.symbol })));

/** 把一支股票寫進頻道並清空輸入框。重複的不加。 */
const appendStockToChannel = async (channelId: string, symbol: string, name: string) => {
  const current = radioAlarm.value.channels.find((c) => c.id === channelId);
  if (!current || !isStockChannel(current)) return;
  if (current.stocks.some((st) => st.symbol === symbol)) {
    showToast('已經加過這支了');
    return;
  }
  const channels = radioAlarm.value.channels.map((c) => (
    c.id === channelId && isStockChannel(c) ? { ...c, stocks: [...c.stocks, { symbol, name }] } : c
  ));
  radioStockSymbolDraft.value = '';
  await persistRadioAlarm({ ...radioAlarm.value, channels });
};

/** 金鑰若剛輸入還沒失焦，先寫回，否則查詢會用舊金鑰 */
const flushFugleKeyDraft = async () => {
  if (radioFugleKeyDraft.value.trim() !== radioAlarm.value.fugleApiKey) {
    await persistRadioAlarm({ ...radioAlarm.value, fugleApiKey: radioFugleKeyDraft.value.trim() });
  }
};

/**
 * 加入一支股票，輸入可以是**代號或名稱**。
 *
 * 代號：用目前的金鑰查名稱與現價確認沒打錯；查不到（沒金鑰、離線、代號錯）仍可加入，
 * 只是沒有名稱、並以 Toast 說明原因 —— 早上會念出實際的錯誤。
 * 名稱：以富果的股票清單搜尋；剛好一筆直接加入，多筆跳出候選讓使用者挑，沒有就提示。
 */
const addStockToChannel = async (channelId: string) => {
  const raw = radioStockSymbolDraft.value.trim();
  if (!raw) {
    showToast('請輸入股票代號或名稱');
    return;
  }
  const target = radioAlarm.value.channels.find((c) => c.id === channelId);
  if (!target || !isStockChannel(target)) return;

  await flushFugleKeyDraft();

  const symbol = normalizeStockSymbol(raw);
  radioStockLookupBusy.value = true;
  try {
    if (symbol) {
      if (target.stocks.some((st) => st.symbol === symbol)) {
        showToast('已經加過這支了');
        return;
      }
      let name = '';
      const found = await RadioAlarmService.lookupStock(symbol);
      if (found.ok) {
        name = found.name;
        showToast(`${describeStock({ symbol, name })}，目前 ${found.price} 元`);
      } else {
        showToast({ message: `查不到 ${symbol}：${found.error}。仍已加入，早上會念出實際狀況。`, duration: 4000 });
      }
      await appendStockToChannel(channelId, symbol, name);
      return;
    }

    const result = await RadioAlarmService.searchStocks(raw);
    if (!result.ok) {
      showToast({ message: result.error || '搜尋失敗', duration: 4000 });
      return;
    }
    if (result.matches.length === 0) {
      showToast(`找不到名稱含「${raw}」的股票`);
      return;
    }
    if (result.matches.length === 1) {
      await appendStockToChannel(channelId, result.matches[0].symbol, result.matches[0].name);
      return;
    }
    radioStockMatches.value = result.matches;
    radioStockPickerFor.value = channelId;
    showRadioStockPicker.value = true;
  } catch (e) {
    reportError('股票報價頻道', e);
    showToast(String((e as { message?: string })?.message ?? e));
  } finally {
    radioStockLookupBusy.value = false;
  }
};

// ---- 文字轉語音的聲音與語速（全域）----

const radioVoices = ref<TtsVoice[]>([]);
const radioVoicesBusy = ref(false);
const radioVoiceError = ref('');
const showRadioVoicePicker = ref(false);

/** 同區域內依順序給字母編號，讓「聲音 A／B／C」在清單與按鈕上一致 */
const radioVoiceLabels = computed(() => {
  const counter = new Map<string, number>();
  const labels = new Map<string, string>();
  for (const v of radioVoices.value) {
    const n = counter.get(v.locale) ?? 0;
    counter.set(v.locale, n + 1);
    labels.set(v.name, describeTtsVoice(v, n));
  }
  return labels;
});

const radioCurrentVoiceLabel = computed(() => {
  const name = radioAlarm.value.ttsVoice;
  if (!name) return '系統預設';
  return radioVoiceLabels.value.get(name) ?? '已選定（點開查看）';
});

const radioVoiceActions = computed(() => [
  { name: '系統預設', voice: '', color: radioAlarm.value.ttsVoice === '' ? '#0f172a' : undefined },
  ...radioVoices.value.map((v) => ({
    name: radioVoiceLabels.value.get(v.name) ?? v.name,
    subname: v.name,
    voice: v.name,
    color: radioAlarm.value.ttsVoice === v.name ? '#0f172a' : undefined,
  })),
]);

const openRadioVoicePicker = async () => {
  if (isTauri()) return;
  radioVoicesBusy.value = true;
  try {
    const r = await RadioAlarmService.listTtsVoices();
    radioVoices.value = r.voices;
    radioVoiceError.value = r.error || (r.voices.length === 0 ? '引擎裡沒有中文聲音，請到系統設定安裝' : '');
    showRadioVoicePicker.value = true;
  } catch (e) {
    reportError('股票報價頻道', e);
  } finally {
    radioVoicesBusy.value = false;
  }
};

const onRadioVoicePick = (action: { voice: string }) => {
  showRadioVoicePicker.value = false;
  if (action.voice === radioAlarm.value.ttsVoice) return;
  void persistRadioAlarm({ ...radioAlarm.value, ttsVoice: action.voice });
};

/** 正在試聽的聲音名稱；空字串代表試聽「系統預設」，null 代表沒在試聽 */
const radioPreviewingVoice = ref<string | null>(null);
let radioPreviewTimer: ReturnType<typeof setTimeout> | null = null;

/** 按一次念一句範例；再按同一個就停。試聽走媒體音量，靜音時不會出聲。 */
const onRadioVoicePreview = async (voice: string) => {
  if (radioPreviewTimer !== null) { clearTimeout(radioPreviewTimer); radioPreviewTimer = null; }
  if (radioPreviewingVoice.value === voice) {
    radioPreviewingVoice.value = null;
    await RadioAlarmService.stopTtsPreview().catch(() => {});
    return;
  }
  radioPreviewingVoice.value = voice;
  try {
    await RadioAlarmService.previewTtsVoice(voice, radioAlarm.value.ttsSpeechRate);
    // 引擎不回報念完；一句範例約 6 秒，按語速換算後把按鈕還原
    radioPreviewTimer = setTimeout(() => { radioPreviewingVoice.value = null; }, Math.round(6000 / radioAlarm.value.ttsSpeechRate) + 1000);
  } catch (e) {
    radioPreviewingVoice.value = null;
    showToast(String((e as { message?: string })?.message ?? e));
  }
};

const onRadioVoicePickerClosed = () => {
  if (radioPreviewTimer !== null) { clearTimeout(radioPreviewTimer); radioPreviewTimer = null; }
  if (radioPreviewingVoice.value !== null) {
    radioPreviewingVoice.value = null;
    void RadioAlarmService.stopTtsPreview().catch(() => {});
  }
};

const onTtsSpeechRateChange = (value: number | string) => {
  const rate = clampSpeechRate(Number(value));
  if (rate === radioAlarm.value.ttsSpeechRate) return;
  void persistRadioAlarm({ ...radioAlarm.value, ttsSpeechRate: rate });
};

const onRadioStockPick = (action: { symbol: string; name: string }) => {
  const channelId = radioStockPickerFor.value;
  const picked = radioStockMatches.value.find((m) => m.symbol === action.symbol);
  showRadioStockPicker.value = false;
  if (!channelId || !picked) return;
  void appendStockToChannel(channelId, picked.symbol, picked.name);
};

/** 兩種停頓（股票間、下一輪）：用 @change（放開才觸發），避免 stepper 長按時連發寫入 */
const onStockPauseChange = (channelId: string, field: 'pauseSeconds' | 'roundPauseSeconds', value: number | string) => {
  const seconds = clampPauseSeconds(Number(value));
  const target = radioAlarm.value.channels.find((c) => c.id === channelId);
  if (!target || !isStockChannel(target) || target[field] === seconds) return;
  const channels = radioAlarm.value.channels.map((c) => (
    c.id === channelId && isStockChannel(c) ? { ...c, [field]: seconds } : c
  ));
  void persistRadioAlarm({ ...radioAlarm.value, channels });
};

const removeStockFromChannel = (channelId: string, symbol: string) => {
  const channels = radioAlarm.value.channels.map((c) => (
    c.id === channelId && isStockChannel(c) ? { ...c, stocks: c.stocks.filter((st) => st.symbol !== symbol) } : c
  ));
  void persistRadioAlarm({ ...radioAlarm.value, channels });
};

/**
 * 選檔清單（design.md D19）：兩個入口（新增檔案頻道、既有頻道加入檔案）都先開
 * 全手機 mp3／mp4 的清單；目標為空字串即新頻道，否則為要加入的頻道 id。
 */
const showRadioMediaPicker = ref(false);
const radioMediaTarget = ref('');
const radioMediaPickerTitle = computed(() => (radioMediaTarget.value ? '加入檔案' : '新增 mp3／mp4 頻道'));
const radioMediaExistingNames = computed(() => {
  const target = radioAlarm.value.channels.find((c) => c.id === radioMediaTarget.value);
  return target && isFileChannel(target) ? target.files.map((f) => f.displayName) : [];
});

const openRadioMediaPicker = (target: string) => {
  if (isTauri() || radioPickBusy.value) return;
  radioMediaTarget.value = target;
  showRadioMediaPicker.value = true;
};

const addRadioFileChannel = () => openRadioMediaPicker('');
const addFilesToRadioChannel = (id: string) => openRadioMediaPicker(id);

/**
 * 取得副本（清單勾選或系統選檔器）並寫回；成功才關清單，失敗留著讓使用者重試或改選。
 * acquire 收到的 channelId 為 undefined 即新頻道。
 */
const commitRadioMedia = async (acquire: (channelId?: string) => Promise<RadioPickedFiles>) => {
  const target = radioMediaTarget.value;
  const ok = target
    ? await appendFilesToRadioChannel(target, () => acquire(target))
    : await createRadioFileChannel(() => acquire(undefined));
  if (ok) showRadioMediaPicker.value = false;
};

const onRadioMediaConfirm = (uris: string[]) => commitRadioMedia((channelId) => RadioAlarmService.copyMediaFiles(uris, channelId));
/** 退路：清單以外的檔（雲端硬碟、m4a 等）走原本的系統選檔器；清單留在底下，取消時回到清單。 */
const onRadioMediaSystemPicker = () => commitRadioMedia((channelId) => RadioAlarmService.pickFiles(channelId));

/**
 * 新頻道：取得副本 → 整包寫回。回傳頻道是否成立。
 *
 * 複製由原生端保證「全部成功或一個都不留」；寫回若失敗（persistRadioAlarm 會自行
 * 回報並重新載入），這裡再把副本清掉 —— 不留沒有頻道指向的孤兒資料夾。
 */
const createRadioFileChannel = async (acquire: () => Promise<RadioPickedFiles>): Promise<boolean> => {
  if (isTauri() || radioPickBusy.value) return false;
  radioPickBusy.value = true;
  try {
    const picked = await acquire();
    if (picked.cancelled || !picked.channelId) return false;

    const channel: RadioChannel = {
      id: picked.channelId,
      name: defaultFileChannelName(picked.files),
      kind: 'file',
      source: '',
      files: picked.files,
    };
    await persistRadioAlarm({ ...radioAlarm.value, channels: [...radioAlarm.value.channels, channel] });

    if (!radioAlarm.value.channels.some((c) => c.id === picked.channelId)) {
      await RadioAlarmService.removeChannelFiles(picked.channelId).catch(() => {});
      showToast('新增頻道失敗，已清除複製的檔案');
      return false;
    }
    openRadioChannelDetail(picked.channelId);
    return true;
  } catch (e) {
    // 原生端 reject 的訊息已含原因（如空間不足），直接給使用者看
    reportError('廣播鬧鐘', e);
    showToast(String((e as { message?: string })?.message ?? e));
    return false;
  } finally {
    radioPickBusy.value = false;
  }
};

/**
 * 既有檔案頻道加入檔案（design.md D18）：取得副本（複製進該頻道資料夾）→ 接在清單尾端寫回。
 * 回傳是否已加入。複製失敗由原生端只清新副本；寫回失敗（persistRadioAlarm 會自行回報並
 * 重新載入）這裡再把新副本清掉 —— 既有檔案一個都不動。
 */
const appendFilesToRadioChannel = async (id: string, acquire: () => Promise<RadioPickedFiles>): Promise<boolean> => {
  if (isTauri() || radioPickBusy.value) return false;
  radioPickBusy.value = true;
  try {
    const picked = await acquire();
    if (picked.cancelled) return false;
    const newPaths = picked.files.map((f) => f.path);

    const channels = radioAlarm.value.channels.map((c) => (
      c.id === id && isFileChannel(c) ? { ...c, files: [...c.files, ...picked.files] } : c
    ));
    await persistRadioAlarm({ ...radioAlarm.value, channels });

    const after = radioAlarm.value.channels.find((c) => c.id === id);
    const saved = !!after && isFileChannel(after) && newPaths.every((p) => after.files.some((f) => f.path === p));
    if (!saved) {
      await RadioAlarmService.removeFiles(id, newPaths).catch(() => {});
      showToast('加入檔案失敗，已清除複製的檔案');
      return false;
    }
    showToast(`已加入 ${newPaths.length} 個檔案`);
    return true;
  } catch (e) {
    // 原生端 reject 的訊息已含原因（如空間不足），直接給使用者看
    reportError('廣播鬧鐘', e);
    showToast(String((e as { message?: string })?.message ?? e));
    return false;
  } finally {
    radioPickBusy.value = false;
  }
};

/**
 * 移除單一檔案（design.md D18）：至少留一個；正在播這個頻道就先停（播放器手上是舊清單，
 * 循環回來會讀不到被刪的檔）。先寫回設定、確定不再指向它才刪副本。
 */
const removeRadioChannelFile = async (id: string, path: string) => {
  const target = radioAlarm.value.channels.find((c) => c.id === id);
  if (!target || !isFileChannel(target)) return;
  if (!canRemoveFile(target.files)) {
    showToast('頻道至少要有一個檔案；要整個移除請按「移除這個頻道」');
    return;
  }
  if (radioStatus.value?.playingChannelId === id) {
    await RadioAlarmService.stop().catch(() => {});
  }
  const channels = radioAlarm.value.channels.map((c) => (
    c.id === id && isFileChannel(c) ? { ...c, files: c.files.filter((f) => f.path !== path) } : c
  ));
  await persistRadioAlarm({ ...radioAlarm.value, channels });

  const after = radioAlarm.value.channels.find((c) => c.id === id);
  if (after && isFileChannel(after) && !after.files.some((f) => f.path === path)) {
    // 刪不掉只是多佔空間，不打擾使用者
    await RadioAlarmService.removeFiles(id, [path]).catch((e) => console.error('[radioAlarm] 刪除副本失敗', e));
  }
};

/** 調整播放順序：一次移一格，移完立即寫回；下次開始播放即依新順序。 */
const moveRadioChannelFile = (id: string, index: number, delta: -1 | 1) => {
  const target = radioAlarm.value.channels.find((c) => c.id === id);
  if (!target || !isFileChannel(target)) return;
  const files = moveFile(target.files, index, delta);
  if (files === target.files) return;
  const channels = radioAlarm.value.channels.map((c) => (
    c.id === id && isFileChannel(c) ? { ...c, files: [...files] } : c
  ));
  void persistRadioAlarm({ ...radioAlarm.value, channels });
};

const renameRadioChannel = (id: string) => {
  const name = radioChannelNameDraft.value.trim();
  const target = radioAlarm.value.channels.find((c) => c.id === id);
  if (!target || !name || name === target.name) return;
  const channels = radioAlarm.value.channels.map((c) => (c.id === id ? { ...c, name } : c));
  void persistRadioAlarm({ ...radioAlarm.value, channels });
};

/**
 * 移除非內建頻道。指向它的鬧鐘由原生端落回第一個內建頻道（不會消失）；
 * 本地檔案頻道的副本在設定寫回成功後刪除。正在播它就先停。
 */
const removeRadioChannel = async (id: string) => {
  const target = radioAlarm.value.channels.find((c) => c.id === id);
  if (!target || target.kind === 'bcc') return;
  if (radioChannelDetailId.value === id) {
    showRadioChannelDetail.value = false;
    radioChannelDetailId.value = null;
  }
  if (radioStatus.value?.playingChannelId === id) {
    await RadioAlarmService.stop().catch(() => {});
  }
  const channels = radioAlarm.value.channels.filter((c) => c.id !== id);
  await persistRadioAlarm({ ...radioAlarm.value, channels });
  if (isFileChannel(target) && !radioAlarm.value.channels.some((c) => c.id === id)) {
    try {
      await RadioAlarmService.removeChannelFiles(id);
    } catch (e) {
      reportError('廣播鬧鐘', e);
    }
  }
};

/**
 * 音量比例的變更。用 `@change`（放開才觸發）而非 `@update:model-value`：
 * 後者會在一次拖曳中送出數十次寫入與重新排程。播放進行中時原生端會即時套用。
 */
const onRadioVolumeChange = (value: number) => {
  const volumePercent = clampVolume(Number(value));
  if (volumePercent === radioAlarm.value.volumePercent) return;
  void persistRadioAlarm({ ...radioAlarm.value, volumePercent });
};

/** 直播鍵：該頻道沒在播就開始，正在播就停止。不依賴任何鬧鐘的存在。 */
const onRadioLiveToggle = async (channelId: string) => {
  if (isTauri()) return;
  try {
    if (radioStatus.value?.playing) {
      await RadioAlarmService.stop();
    } else {
      await RadioAlarmService.playLive(channelId);
    }
  } catch (e) {
    reportError('中廣直播', e);
  }
  await refreshRadioStatus();
};

/**
 * 主畫面的中廣流行／新聞快捷鈕。播放中的那台再按即停止；按另一台則先停再切換。
 * 與 VLC 的互斥在原生端：開始播放前會先暫停其他播放器並取得長期音訊焦點。
 */
const homeRadios = computed(() => homeRadioButtons(radioAlarm.value.channels));
const homeRadioBusy = ref(false);
/**
 * 主畫面快捷鈕的狀態輪詢：只在電台正在播、且設定對話框沒開（那邊有自己的輪詢）時跑，
 * 讓播放結束或被別處停止後，停止圖示能自己換回電台圖示。
 */
let homeRadioTimer: ReturnType<typeof setInterval> | null = null;
watch(() => radioStatus.value?.playing === true, (playing) => {
  if (playing && homeRadioTimer === null) {
    homeRadioTimer = setInterval(() => {
      if (radioStatusTimer === null && document.visibilityState === 'visible') void refreshRadioStatus();
    }, 5000);
  } else if (!playing && homeRadioTimer !== null) {
    clearInterval(homeRadioTimer);
    homeRadioTimer = null;
  }
});
onUnmounted(() => {
  if (homeRadioTimer !== null) clearInterval(homeRadioTimer);
});
const onHomeRadioToggle = async (channelId: string) => {
  if (isTauri() || homeRadioBusy.value) return;
  homeRadioBusy.value = true;
  try {
    const playingId = radioStatus.value?.playingChannelId ?? '';
    if (radioStatus.value?.playing) await RadioAlarmService.stop();
    if (playingId !== channelId) await RadioAlarmService.playLive(channelId);
  } catch (e) {
    reportError('中廣直播', e);
  } finally {
    homeRadioBusy.value = false;
  }
  await refreshRadioStatus();
};

/** 自我測試：登錄一個兩分鐘後的真鬧鐘，走與早上完全相同的路徑。按完就可以把應用程式關掉。 */
const onRadioSelfTest = async () => {
  radioAlarmBusy.value = true;
  try {
    if (radioStatus.value?.selfTestRegistered) {
      await RadioAlarmService.cancelSelfTest();
      showToast('已取消測試鬧鐘');
    } else {
      const at = await RadioAlarmService.scheduleSelfTest();
      showToast(at > 0
        ? '兩分鐘後會響。現在可以把本程式完全關掉，等它自己響。'
        : '登錄測試鬧鐘失敗，請確認系統是否允許精確鬧鐘');
    }
  } catch (e) {
    reportError('鬧鐘測試', e);
  } finally {
    radioAlarmBusy.value = false;
    await refreshRadioStatus();
  }
};

const onRadioTest = async () => {
  radioAlarmBusy.value = true;
  try {
    await RadioAlarmService.test();
    showToast('試播開始，30 秒後自動停止');
  } catch (e) {
    reportError('試播', e);
  } finally {
    radioAlarmBusy.value = false;
    await refreshRadioStatus();
  }
};

const onRadioStop = async () => {
  try {
    await RadioAlarmService.stop();
  } catch (e) {
    reportError('廣播鬧鐘', e);
  }
  await refreshRadioStatus();
};

const onRadioRequestNotification = async () => {
  try {
    await RadioAlarmService.requestNotificationPermission();
  } catch (e) {
    reportError('廣播鬧鐘', e);
  }
  await refreshRadioStatus();
};

const onRadioOpenExactAlarmSettings = () => {
  RadioAlarmService.openExactAlarmSettings().catch((e) => reportError('廣播鬧鐘', e));
};

const onRadioOpenBatterySettings = () => {
  RadioAlarmService.openBatteryOptimizationSettings().catch((e) => reportError('廣播鬧鐘', e));
};

/**
 * 取走原生端留下的播放失敗摘要，寫入錯誤紀錄。
 * 失敗當下不直接寫：紀錄住在 WebView 的儲存中，而失敗發生時 WebView 多半沒在跑。
 */
const drainRadioAlarmJournal = async () => {
  if (isTauri()) return;
  try {
    const pending = await RadioAlarmService.consumeJournal();
    if (!pending.hasEntry || !pending.message) return;
    reportError('廣播鬧鐘', pending.message, pending.time);
  } catch (e) {
    console.error('[radioAlarm] 讀取失敗紀錄失敗', e);
  }
};

watch(showSettingsModal, (open) => {
  if (!open) {
    stopRadioStatusPolling();
    return;
  }
  // 每次開啟都自收合開始 —— 卡片的摘要那一行已交代設定了什麼
  radioExpandedId.value = null;
  radioAdvanced.value = false;
  void loadRadioAlarm();
  void loadCarBluetooth();
  void loadCarSchedule();
  void loadWatchNotify();
  void loadAutoUpdate();
  startRadioStatusPolling();
});

onUnmounted(() => {
  stopRadioStatusPolling();
});
// 設定項的變更由 useStorage 自動持久化，此處僅提供使用者回饋
const saveWifiConfig = () => {
  showToast('Wi-Fi 設定已儲存');
};

const activeTab = ref(0);
const wifiQrCodeValue = computed(() => {
  if (!wifiSsid.value) return '';
  return `WIFI:S:${wifiSsid.value};T:WPA;P:${wifiPassword.value};;`;
});

const serverStatus = ref({
  isActive: false,
  ip: '',
  uploadSpeedBps: 0,
  devices: {} as Record<string, number>
});

const formatSpeedBps = (bps: number) => {
  if (!bps || bps === 0) return '0 KB/s';
  if (bps > 1024 * 1024) return (bps / (1024 * 1024)).toFixed(2) + ' MB/s';
  return (bps / 1024).toFixed(1) + ' KB/s';
};

const formattedUploadSpeed = computed(() => {
  return formatSpeedBps(serverStatus.value.uploadSpeedBps);
});

const formatBytes = (bytes: number) => {
  if (bytes === 0) return '0 B';
  const k = 1024;
  const sizes = ['B', 'KB', 'MB', 'GB'];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  const val = bytes / Math.pow(k, i);
  if (sizes[i] === 'GB') {
    return parseFloat(val.toFixed(2)) + ' GB';
  }
  return Math.floor(val) + ' ' + sizes[i];
};

DownloadService.addListener('serverUploadSpeed', (info: any) => {
  if (info && typeof info.speed === 'number') {
    serverStatus.value.uploadSpeedBps = info.speed;
    if (info.devices) {
      serverStatus.value.devices = info.devices;
    } else {
      serverStatus.value.devices = {};
    }
  }
});

// buildTaskDisplayTitle 已移至 services/displayFormat.ts（純函式，可被測試引用）



const expandAll = () => {
  taskStore.setAllExpanded(true);
  remoteTasks.value.forEach(task => {
    if (task.type === 'channel') {
      task.expanded = true;
      if (task.playlists) {
        task.playlists.forEach((p: any) => p.expanded = true);
      }
    }
  });
};

const collapseAll = () => {
  taskStore.setAllExpanded(false);
  remoteTasks.value.forEach(task => {
    if (task.type === 'channel') {
      task.expanded = false;
      if (task.playlists) {
        task.playlists.forEach((p: any) => p.expanded = false);
      }
    }
  });
};

const isAllExpanded = ref(true);
const toggleExpandAll = () => {
  isAllExpanded.value = !isAllExpanded.value;
  if (isAllExpanded.value) {
    expandAll();
  } else {
    collapseAll();
  }
};
const isProcessingQueue = ref(false);

const showPlaylistModal = ref(false);
const parsedChannelTitle = ref('');
const parsedPlaylistTitle = ref('');
const parsedPlaylistItems = ref<PlaylistItem[]>([]);
/** 本次勾選明細是否來自關鍵字搜尋：是則子任務的頻道前綴留空，由下載回報的實際頻道名補上。 */
const parsedSourceIsSearch = ref(false);

/**
 * 補齊可被取消：對話框關閉（略過或確認）皆停止背景行程 ——
 * 確認後清單已定案交給下載，補齊不再有意義；略過則使用者根本不需要它。
 */
const onBatchModalCancel = () => {
  DownloadService.cancelEnrich().catch(e => console.warn('取消補齊失敗', e));
};

const onBatchModalConfirm = (selectedItems: PlaylistItem[]) => {
  DownloadService.cancelEnrich().catch(e => console.warn('取消補齊失敗', e));

  if (!selectedItems || selectedItems.length === 0) {
    showToast('請至少勾選一部影片');
    return;
  }

  const cleanChannel = parsedChannelTitle.value.replace(/[\/\\:*?"<>|]/g, '_').trim();
  const cleanPlaylist = parsedPlaylistTitle.value.replace(/[\/\\:*?"<>|]/g, '_').trim();
  const subFolderPath = `${cleanChannel}/${cleanPlaylist}`;

  const newSubTasks: DownloadTask[] = selectedItems.map(item => {
    const timeMatch = item.title ? item.title.match(/\s*(\(\d{4}\/\d{2}\/\d{2}[^\)]*\))$/) : null;
    const pubTime = timeMatch ? timeMatch[1].replace(/[()]/g, '').trim() : '';
    const raw = item.title ? item.title.replace(/\s*\(\d{4}\/\d{2}\/\d{2}[^\)]*\)$/, '').trim() : '';
    const finalTitle = buildTaskDisplayTitle(raw || item.title, '', pubTime);

    return {
      id: taskStore.nextTaskId(),
      type: 'file',
      isGroup: false,
      url: item.url,
      title: finalTitle || item.title,
      rawTitle: raw || item.title,
      publishTimeStr: pubTime,
      // 搜尋結果橫跨多個頻道，統一前綴「YouTube 搜尋」會汙染檔名 ——
      // 留空讓下載完成回報的實際頻道名經既有補值機制填入。
      channelPrefix: parsedSourceIsSearch.value ? '' : parsedChannelTitle.value,
      status: 'pending',
      progress: 0,
      eta: '',
      line: '排隊等待中...',
      path: '',
      errorMsg: '',
      mediaUri: '',
      isAudio: mp3Mode.value,
      subFolder: subFolderPath
    };
  });


  let channelGroup = tasks.value.find(t => t.type === 'channel' && t.channelTitle === parsedChannelTitle.value) as ChannelGroupTask | undefined;

  if (channelGroup) {
    channelGroup.status = 'pending';
    let existingPlaylist = channelGroup.playlists.find(p => p.playlistTitle === parsedPlaylistTitle.value);
    if (existingPlaylist) {
      existingPlaylist.subTasks.push(...newSubTasks);
      existingPlaylist.status = 'pending';
      existingPlaylist.expanded = true;
    } else {
      channelGroup.playlists.push({
        id: taskStore.nextTaskId(),
        type: 'playlist',
        playlistTitle: parsedPlaylistTitle.value,
        status: 'pending',
        expanded: true,
        subTasks: newSubTasks
      });
    }
  } else {
    channelGroup = {
      id: taskStore.nextTaskId(),
      type: 'channel',
      isChannelGroup: true,
      channelTitle: parsedChannelTitle.value,
      status: 'pending',
      expanded: true,
      playlists: [{
        id: taskStore.nextTaskId(),
        type: 'playlist',
        playlistTitle: parsedPlaylistTitle.value,
        status: 'pending',
        expanded: true,
        subTasks: newSubTasks
      }]
    };
    tasks.value.push(channelGroup);
  }

  showToast(`已成功加入播放清單 (${selectedItems.length} 部影片)`);
  processQueue();
};

const removePlaylistGroup = (channel: ChannelGroupTask, playlistId: number) => {
  const playlist = channel.playlists.find(p => p.id === playlistId);
  const doRemove = () => taskStore.removePlaylistFromChannel(channel, playlistId);

  if (confirmClearSingle.value) {
    showDialog({
      title: '確認清除播放清單',
      message: `確定要清除「${playlist?.playlistTitle || '播放清單'}」任務紀錄嗎？\n(這只會清除畫面上的紀錄，不會刪除已下載的實體檔案)`,
      showCancelButton: true,
    }).then(() => {
      doRemove();
    }).catch(() => {});
  } else {
    doRemove();
  }
};

const removeChannelGroup = (channelId: number) => {
  const channel = tasks.value.find(t => t.id === channelId) as ChannelGroupTask | undefined;
  const doRemove = () => taskStore.removeTaskById(channelId);

  if (confirmClearSingle.value || confirmClearAll.value) {
    showDialog({
      title: '確認清除頻道紀錄',
      message: `確定要清除「${channel?.channelTitle || '頻道'}」卡片與其所有播放清單紀錄嗎？\n(這只會清除畫面上的紀錄，不會刪除已下載的實體檔案)`,
      showCancelButton: true,
    }).then(() => {
      doRemove();
    }).catch(() => {});
  } else {
    doRemove();
  }
};

const deletePlaylistFiles = async (channel: ChannelGroupTask, playlist: PlaylistGroupTask) => {
  const completed = playlist.subTasks.filter(s => s.status === 'success');
  if (completed.length === 0) {
    showToast('此清單無已完成的下載檔案');
    return;
  }

  const doDelete = async () => {
    let successCount = 0;
    for (const task of completed) {
      try {
        await DownloadService.deleteMediaFile({ uri: task.mediaUri, path: task.path });
        playlist.subTasks = playlist.subTasks.filter(s => s.id !== task.id);
        successCount++;
      } catch (e) {
        console.error('Failed to delete file', e);
      }
    }
    if (playlist.subTasks.length === 0) {
      removePlaylistGroup(channel, playlist.id);
    }
    showToast(`已成功刪除 ${successCount} 個檔案`);
  };

  if (confirmDeleteSingle.value) {
    showDialog({
      title: '確認刪除檔案',
      message: `確定要從設備中徹底刪除「${playlist.playlistTitle}」內已下載的 ${completed.length} 個檔案嗎？`,
      showCancelButton: true,
    }).then(() => {
      doDelete();
    }).catch(() => {});
  } else {
    doDelete();
  }
};

const deleteChannelFiles = async (channel: ChannelGroupTask) => {
  const completedTasks: DownloadTask[] = [];
  channel.playlists.forEach(pl => {
    pl.subTasks.filter(s => s.status === 'success').forEach(s => completedTasks.push(s));
  });

  if (completedTasks.length === 0) {
    showToast('此頻道無已完成的下載檔案');
    return;
  }

  const doDelete = async () => {
    let successCount = 0;
    for (const task of completedTasks) {
      try {
        await DownloadService.deleteMediaFile({ uri: task.mediaUri, path: task.path });
        removeTaskDirect(task.id);
        successCount++;
      } catch (e) {
        console.error('Failed to delete file', e);
      }
    }
    showToast(`已成功刪除 ${successCount} 個檔案`);
  };

  if (confirmDeleteAll.value || confirmDeleteSingle.value) {
    showDialog({
      title: '確認刪除頻道檔案',
      message: `確定要從設備中徹底刪除「${channel.channelTitle}」頻道內所有已下載的 ${completedTasks.length} 個檔案嗎？`,
      showCancelButton: true,
    }).then(() => {
      doDelete();
    }).catch(() => {});
  } else {
    doDelete();
  }
};

const removeSubTask = (playlist: PlaylistGroupTask, subId: number) => {
  const doRemove = () => taskStore.removeSubTask(playlist, subId);

  // 這一顆與旁邊的刪檔鍵只差顏色，少了二次確認就沒有挽回的餘地；
  // 頻道 > 播放清單 > 子項這條路徑先前漏接了「清除列表 - 單一」開關，
  // 使得同一個動作在單一任務卡片上會問、在子項上卻直接清掉
  if (confirmClearSingle.value) {
    showDialog({
      title: '確認清除紀錄',
      message: '確定要清除這筆任務紀錄嗎？\n(這只會清除畫面上的紀錄，不會刪除您下載的實體檔案)',
      showCancelButton: true,
    }).then(() => {
      doRemove();
    }).catch(() => {});
  } else {
    doRemove();
  }
};


const getStatusType = (status: string) => {
  switch (status) {
    case 'pending': return 'warning';
    case 'downloading': return 'primary';
    case 'success': return 'success';
    case 'error': return 'danger';
    default: return 'default';
  }
};

const getStatusText = (status: string) => {
  switch (status) {
    case 'pending': return '等待中';
    case 'downloading': return '下載中';
    case 'success': return '已完成';
    case 'error': return '失敗';
    default: return status;
  }
};

const addTask = async (urlToAdd: string) => {
  // 非網址文字視為 YouTube 搜尋關鍵字，但必須先徵詢確認 ——
  // 打錯的網址（漏掉協定前綴）才有機會在這裡被使用者認出並取消。
  let searchKeyword = '';
  if (!urlToAdd.startsWith('http://') && !urlToAdd.startsWith('https://')) {
    const keyword = urlToAdd.trim();
    if (!keyword) {
      showToast('請輸入正確的影音網址');
      return;
    }
    try {
      await showConfirmDialog({
        title: 'YouTube 搜尋',
        message: `要用 YouTube 搜尋「${keyword}」嗎？`,
        confirmButtonText: '搜尋',
        cancelButtonText: '取消',
        confirmButtonColor: '#1989fa'
      });
    } catch {
      // 取消：不執行任何動作，保留輸入框內容供修正
      return;
    }
    searchKeyword = keyword;
    urlToAdd = buildYouTubeSearchUrl(keyword);
  }

  // 來源的一切判斷（是否多片、要不要事前確認、能否追蹤、進度鍵、
  // 項目網址組法）皆由 sourceProfiles.ts 的能力表提供，此處不再比對字串。
  const sourceProfile = resolveSourceProfile(urlToAdd);

  if (sourceProfile.kind === 'unsupported') {
    // 已知不支援：明講，而非讓它落入 generic extractor 後產生困惑的失敗。
    // 置於追蹤詢問之前 —— 不支援的來源連問都不該問。
    showToast({
      message: `${sourceProfile.label}目前無法解析`,
      duration: 4000,
      closeOnClick: true
    });
    return;
  }

  // 能否加入自動追蹤由能力表宣告；此處另排除子頁面 —— 那是網址形狀的
  // 問題（頻道底下的 /watch 或 /playlist），與來源本身的能力無關。
  const isStrictChannelUrl = sourceProfile.supportsChannelTracking
    && !urlToAdd.includes('/watch')
    && !urlToAdd.includes('/playlist');

  if (isStrictChannelUrl) {
    try {
      showLoadingToast({
        message: '正在檢查頻道資訊...',
        forbidClick: true,
        duration: 0
      });
      const channelInfo = await DownloadService.resolveYouTubeChannel(urlToAdd);
      closeToast();
      
      const isMonitored = monitoredChannels.value.some(c => c.channelId === channelInfo.channelId);
      
      if (!isMonitored) {
        try {
          await showConfirmDialog({
            title: '發現新頻道',
            message: `您輸入的是頻道網址。是否要將「${channelInfo.title || urlToAdd}」加入自動追蹤清單？\n\n加入後系統將每小時自動為您檢查並下載新影片。`,
            confirmButtonText: '加入追蹤',
            cancelButtonText: '不加入',
            confirmButtonColor: '#1989fa'
          });
          // Confirm
          monitoredChannels.value.push({
            channelId: channelInfo.channelId,
            title: channelInfo.title || urlToAdd,
            thumbnail: isGenericChannelThumbnail(channelInfo.thumbnail) ? '' : (channelInfo.thumbnail ?? ''),
            enabled: true,
            lastCheckTime: Date.now(),
            keywords: []
          });
          // 設定項的變更由 useStorage 自動持久化
          showToast('已加入自動追蹤清單');
        } catch {
          // Cancelled - do nothing, just proceed
        }
      }
      
      try {
        await showConfirmDialog({
          title: '掃描歷史明細',
          message: `是否要掃描「${channelInfo.title || urlToAdd}」的歷史影片明細？\n\n(若頻道影片較多，可能需要較長時間)`,
          confirmButtonText: '掃描並選擇下載',
          cancelButtonText: '略過',
          confirmButtonColor: '#1989fa'
        });
        // Confirm - fall through to playlist scanning
      } catch {
        // Cancelled - abort parsing
        return;
      }
    } catch (e) {
      closeToast();
      console.warn('Failed to resolve channel info for tracking prompt:', e);
    }
  }

  const isPlaylistUrl = sourceProfile.kind === 'collection';

  // 搜尋來源的分流：提示文案、群組標題、無結果訊息都與一般清單不同。
  const isSearchParse = sourceProfile.id === 'youtube-search';

  // 高成本的創作者頁面解析須先徵詢確認。
  // 刻意不併入 isStrictChannelUrl：那條路徑會連帶詢問「加入自動追蹤」，
  // 而 TikTok／Douyin 沒有追蹤能力，resolveYouTubeChannel 對它們也不適用。
  const isCreatorPageUrl = sourceProfile.needsPreParseConfirm;

  // 本次要抓的批次範圍，由該來源已記錄的進度決定。
  // 多序列來源（YouTube 頻道的 Videos／Live／Shorts）逐序列記錄 ——
  // 以合計筆數定址會讓較長的分頁在合計超過其長度後再也取不到內容。
  const progressKey = parseProgressKey(urlToAdd);
  const multiSequence = sourceProfile.expandsToSequences;
  let progressView = collectSourceProgress(parseProgress.value, progressKey, multiSequence);
  let fetchedBefore = progressView.sequences[SINGLE_SEQUENCE]?.fetched || 0;
  const sourceComplete = progressView.allComplete;

  const restartFromScratch = () => {
    parseProgress.value = resetSourceProgress(parseProgress.value, progressKey, multiSequence);
    progressView = collectSourceProgress(parseProgress.value, progressKey, multiSequence);
    fetchedBefore = 0;
  };

  // 有進度時一律徵詢確認（讓使用者知道本次抓的是哪一段）；
  // 無進度時只有高成本的創作者頁面才需要事前確認。
  if (isPlaylistUrl && (isCreatorPageUrl || progressView.hasAny)) {
    // 多序列來源不報單一合計數字 —— 「200」對它的意義是「每序列 200」。
    const rangeHint = describeNextBatch(progressView, multiSequence);
    let message: string;
    let confirmText: string;

    if (sourceComplete) {
      message = `此來源先前已抓完（${describeProgress(progressView, multiSequence)}）。

要從頭重新抓取嗎？`;
      confirmText = '從頭開始';
    } else if (progressView.hasAny) {
      message = `此來源已抓過 ${describeProgress(progressView, multiSequence)}。

本次將抓取 ${rangeHint}。`;
      confirmText = '繼續抓下一批';
    } else if (multiSequence) {
      message = `此網址指向創作者的全部作品，底下可能有多個分頁。

本次將抓取${rangeHint}，其餘可日後再次輸入同一網址接續抓取。`;
      confirmText = '掃描並選擇下載';
    } else {
      message = `此網址指向創作者的全部作品。

本次將抓取前 ${PARSE_BATCH_SIZE} 部，其餘可日後再次輸入同一網址接續抓取。`;
      confirmText = '掃描並選擇下載';
    }

    try {
      await showConfirmDialog({
        title: sourceComplete ? '重新抓取' : '掃描創作者頁面',
        message,
        confirmButtonText: confirmText,
        cancelButtonText: '略過',
        confirmButtonColor: '#1989fa'
      });
      if (sourceComplete) restartFromScratch();
    } catch {
      // 抓到一半時，取消後再問一次是否改為從頭開始（Vant 對話框只有兩個按鈕）
      if (progressView.hasAny && !sourceComplete) {
        try {
          await showConfirmDialog({
            title: '從頭開始？',
            message: `要改為從第 1 部重新抓取嗎？\n\n(先前記錄的 ${fetchedBefore} 部進度會被清除)`,
            confirmButtonText: '從頭開始',
            cancelButtonText: '放棄',
            confirmButtonColor: '#1989fa'
          });
          restartFromScratch();
        } catch {
          return;
        }
      } else {
        // 使用者略過：不啟動解析，也不顯示載入提示
        return;
      }
    }
  }

  if (isPlaylistUrl) {
    // 解析已結束（成功／失敗／逾時）後，關閉提示不應再被視為使用者取消。
    let parseSettled = false;
    let parseCancelled = false;
    let timeoutTimer: ReturnType<typeof setTimeout> | null = null;
    const abortParse = () => {
      DownloadService.cancelParsePlaylist().catch(e => console.warn('取消解析失敗', e));
    };

    openParsingModal(isSearchParse ? '正在搜尋 YouTube...' : '正在解析播放清單資訊...', () => {
      if (!parseSettled) {
        parseSettled = true;
        parseCancelled = true;
        abortParse();
      }
    });

    try {
      // 總時長的唯一保證：--socket-timeout 只約束單次連線，擋不住反覆重試。
      const timeoutPromise = new Promise<never>((_, reject) => {
        timeoutTimer = setTimeout(() => reject(new Error('PARSE_TIMEOUT')), PARSE_TIMEOUT_MS);
      });
      // 多序列來源的續抓：各序列帶自己的起點，而非以合計筆數定址。
      const pending = multiSequence ? pendingSequences(progressView) : {};
      const isSequenceContinuation = Object.keys(pending).length > 0;

      const res = await Promise.race([
        DownloadService.parsePlaylist(
          urlToAdd,
          isSequenceContinuation ? { sequences: pending } : { fetched: fetchedBefore }
        ),
        timeoutPromise
      ]);
      parseSettled = true;
      if (timeoutTimer) clearTimeout(timeoutTimer);
      closeParsingModal();

      // 解析在使用者按下取消後才回來：尊重取消，不彈出嚮導對話框。
      if (parseCancelled) return;

      // 只有解析成功才推進進度；失敗、逾時、取消都不動，使用者可原地重試。
      // 推進量取實際回傳筆數（未勾選的也算看過了）。
      // 不記進度的來源（搜尋）跳過：結果非穩定序列，記了只會觸發錯誤的續抓詢問。
      if (sourceProfile.tracksParseProgress !== false) {
        if (res.sequenceReturns) {
          // 多序列：逐序列推進，未回傳的序列不動（例如已抓完者本就不再請求）。
          parseProgress.value = applySequenceResults(
            parseProgress.value, progressKey, pending, res.sequenceReturns
          );
        } else {
          parseProgress.value = {
            ...parseProgress.value,
            [progressKey]: advanceParseProgress(fetchedBefore, res.items?.length || 0)
          };
        }
      }

      if (!res.items || res.items.length === 0) {
        showToast(isSearchParse
          ? '找不到相關影片'
          : (fetchedBefore > 0 ? '已無更多影片可抓取' : '此播放清單無可下載的影片'));
        return;
      }

      // 搜尋結果橫跨多個頻道，群組固定為「YouTube 搜尋 / <關鍵字>」；
      // yt-dlp 頂層 title 實測就是關鍵字，但不依賴它。
      parsedChannelTitle.value = isSearchParse ? 'YouTube 搜尋' : res.channelTitle;
      parsedPlaylistTitle.value = isSearchParse ? searchKeyword : res.playlistTitle;
      parsedSourceIsSearch.value = isSearchParse;

      // 收集目前已被加入/下載過的網址
      const existingUrls = new Set<string>();
      tasks.value.forEach(t => {
        if (t.type === 'channel') {
          t.playlists.forEach(pl => {
            pl.subTasks.forEach(s => existingUrls.add(s.url));
          });
        } else {
          existingUrls.add(t.url);
        }
      });

      const freshItems = res.items.filter(i => !existingUrls.has(i.url));

      if (freshItems.length === 0) {
        showToast('此播放清單所有影片均已存在或已下載過');
        return;
      }

      parsedPlaylistItems.value = freshItems;
      showPlaylistModal.value = true;
      url.value = '';

      // 補齊在對話框已顯示之後才啟動 —— 不延後使用者看到清單。
      // 只有 metadata 不完整的來源才需要（見來源能力表 flatMetadata）。
      if (sourceProfile.flatMetadata === 'none') {
        DownloadService.enrichPlaylistItems(
          freshItems.map(i => i.url),
          (chunk: EnrichedItem[]) => {
            // 就地更新欄位，id 序列不變 —— 勾選狀態以 id 記錄，
            // 換掉序列會讓已勾選的項目對不上。
            parsedPlaylistItems.value = mergeEnriched(parsedPlaylistItems.value, chunk);
          }
        ).catch(e => console.warn('補齊失敗', e));
      }
    } catch (e: any) {
      const wasTimeout = e?.message === 'PARSE_TIMEOUT';
      parseSettled = true;
      if (timeoutTimer) clearTimeout(timeoutTimer);
      closeParsingModal();

      if (wasTimeout) {
        // 逾時同樣要終止背景行程，否則會留下持續重試的孤兒行程。
        abortParse();
        showToast(`解析逾時（超過 ${Math.round(PARSE_TIMEOUT_MS / 1000)} 秒），已中止`);
      } else if (e?.message !== PARSE_CANCELLED) {
        reportError('解析播放清單', e);
      }
      // 使用者主動取消不顯示錯誤訊息
    }
    return;
  }
  
  // 避免重複排隊完全一樣的 pending 網址
  const isDuplicate = tasks.value.some(t => t.type !== 'channel' && t.url === urlToAdd && (t.status === 'pending' || t.status === 'downloading'));
  if (isDuplicate) {
    showToast('此網址已經在下載佇列中');
    return;
  }

  tasks.value.push({
    id: taskStore.nextTaskId(),
    type: 'file',
    isGroup: false,
    url: urlToAdd,
    title: '',
    rawTitle: '',
    publishTimeStr: '',
    channelPrefix: '',
    status: 'pending',
    progress: 0,
    eta: '',
    line: '排隊等待中...',
    path: '',
    errorMsg: '',
    mediaUri: '',
    isAudio: mp3Mode.value
  });

  
  url.value = ''; // 清空輸入框
  showToast('已加入下載佇列');
  
  // 嘗試啟動佇列處理
  processQueue();
};

const onSubmit = () => {
  addTask(url.value);
};

// PERMANENT_DOWNLOAD_ERRORS / LIVE_RELATED_ERRORS / matchPermanentError
// 已移至 services/downloadErrors.ts（純函式，可被測試引用），連同其說明註解。

const getNextPendingTask = (): { task: DownloadTask; parentPlaylist?: PlaylistGroupTask; parentChannel?: ChannelGroupTask } | null => {
  for (const item of tasks.value) {
    if (item.type === 'channel') {
      for (const pl of item.playlists) {
        const sub = pl.subTasks.find(s => s.status === 'pending');
        if (sub) return { task: sub, parentPlaylist: pl, parentChannel: item };
      }
    } else {
      if (item.status === 'pending') return { task: item as DownloadTask };
    }
  }
  return null;
};

const processQueue = async () => {
  if (isProcessingQueue.value) return;
  
  const pendingInfo = getNextPendingTask();
  if (!pendingInfo) return;

  const { task: nextTask, parentPlaylist, parentChannel } = pendingInfo;

  isProcessingQueue.value = true;
  nextTask.status = 'downloading';
  nextTask.line = '準備開始下載...';
  if (parentPlaylist) parentPlaylist.status = 'downloading';
  if (parentChannel) parentChannel.status = 'downloading';

  const MAX_RETRIES = 3;
  let attempt = 0;

  while (attempt <= MAX_RETRIES) {
    if (attempt > 0) {
      nextTask.line = `下載失敗，正在進行第 ${attempt} 次重試 (共 ${MAX_RETRIES} 次)...`;
      await new Promise(resolve => setTimeout(resolve, 2000));
      // 檢查是否在此期間被手動取消
      if (nextTask.errorMsg === '已手動中止下載' || nextTask.line === '已手動中止下載') {
        break;
      }
    }

    try {
      const result = await DownloadService.download({
        url: nextTask.url,
        mp3: nextTask.isAudio,
        subFolder: nextTask.subFolder
      });
      nextTask.status = 'success';
      nextTask.progress = 100;
      nextTask.path = result.path;
      
      // 結構化屬性更新
      if (result.rawTitle) {
        nextTask.rawTitle = result.rawTitle;
      } else if (result.title) {
        nextTask.rawTitle = result.title;
      }

      if (result.publishTimeStr) {
        nextTask.publishTimeStr = result.publishTimeStr;
      }
      if (result.channelPrefix && !nextTask.channelPrefix) {
        nextTask.channelPrefix = result.channelPrefix;
      }

      // 若結構化欄位尚未填入，嘗試從原 title 反向解析
      if (!nextTask.publishTimeStr && nextTask.title) {
        const timeMatch = nextTask.title.match(/\s*(\(\d{4}\/\d{2}\/\d{2}[^\)]*\))$/);
        if (timeMatch) nextTask.publishTimeStr = timeMatch[1].replace(/[()]/g, '').trim();
      }
      if (!nextTask.channelPrefix && nextTask.title) {
        const prefixMatch = nextTask.title.match(/^\[([^\]]+)\]/);
        if (prefixMatch) nextTask.channelPrefix = prefixMatch[1].trim();
      }

      // 統一合成最終標題，確保時間標記與頻道前綴完整保留
      nextTask.title = buildTaskDisplayTitle(
        nextTask.rawTitle || result.title || nextTask.title || '',
        nextTask.channelPrefix,
        nextTask.publishTimeStr
      );

      if (result.quality) nextTask.quality = result.quality;
      if (result.fileSizeBytes) nextTask.fileSizeBytes = result.fileSizeBytes;
      nextTask.mediaUri = result.mediaUri || '';
      nextTask.line = nextTask.isAudio ? '音樂已轉換完成 (MP3)' : '影片已處理完畢並合併成功';

      break;
    } catch (error: any) {
      const errorMsgStr = String(error.message || error);
      if (errorMsgStr.includes('CANCELLED_BY_USER') || nextTask.line === '已手動中止下載' || nextTask.line === '已中止下載' || nextTask.errorMsg === '已手動中止下載') {
        nextTask.status = 'error';
        nextTask.errorMsg = '已手動中止下載';
        nextTask.line = '已手動中止下載';
        break;
      }

      // 確定性錯誤重試必然再次失敗，立即結束並如實說明原因，
      // 不再顯示暗示問題可能是暫時性的「已自動重試 N 次」。
      const { permanent, liveRelated, botCheck } = matchPermanentError(errorMsgStr);
      if (permanent) {
        nextTask.status = 'error';
        // bot 驗證綁定網路 IP（行動網路共用 IP 常中），yt-dlp 的英文 cookies 指引
        // 對手機使用者毫無幫助，改給可行動的提示（見 fix-bot-check-no-retry）。
        nextTask.errorMsg = liveRelated
          ? '此影片為直播或尚未開播，暫時無法下載'
          : botCheck
            ? BOT_CHECK_USER_MESSAGE
            : errorMsgStr;
        nextTask.line = nextTask.errorMsg;
        break;
      }

      attempt++;
      if (attempt > MAX_RETRIES) {
        nextTask.status = 'error';
        nextTask.errorMsg = `已自動重試 ${MAX_RETRIES} 次仍失敗: ${errorMsgStr}`;
        nextTask.line = nextTask.errorMsg;
      } else {
        nextTask.line = `下載失敗，準備進行第 ${attempt}/${MAX_RETRIES} 次自動重試...`;
      }
    }
  }

  // 手錶通知（watch-notify D4）：單一影片各發一則；頻道群組只在全部跑完時發一則摘要
  if (!parentChannel) postWatchNotify('download', describeTaskEnd(nextTask));

  if (parentPlaylist) {
    const allSubDone = parentPlaylist.subTasks.every(s => s.status === 'success' || s.status === 'error');
    if (allSubDone) {
      const hasError = parentPlaylist.subTasks.some(s => s.status === 'error');
      parentPlaylist.status = hasError ? 'error' : 'success';
    }
  }
  if (parentChannel) {
    const allPlDone = parentChannel.playlists.every(p => p.status === 'success' || p.status === 'error');
    if (allPlDone) {
      const hasError = parentChannel.playlists.some(p => p.status === 'error');
      parentChannel.status = hasError ? 'error' : 'success';
      postWatchNotify('download', describeChannelEnd(parentChannel));
    }
  }
  isProcessingQueue.value = false;
  processQueue(); 
};

const retryTask = (id: number) => {
  let found = false;
  for (const item of tasks.value) {
    if (item.type === 'channel') {
      for (const pl of item.playlists) {
        const sub = pl.subTasks.find(s => s.id === id);
        if (sub) {
          sub.status = 'pending';
          sub.progress = 0;
          sub.errorMsg = '';
          sub.line = '等待重試...';
          found = true;
          break;
        }
      }
      if (found) break;
    } else if (item.id === id) {
      item.status = 'pending';
      item.progress = 0;
      item.errorMsg = '';
      item.line = '等待重試...';
      found = true;
      break;
    }
  }
  if (found) {
    processQueue();
  }
};

const batchRetryDownloads = () => {
  let found = false;
  tasks.value.forEach(t => {
    if (t.type === 'channel') {
      t.playlists.forEach(pl => {
        pl.subTasks.forEach(s => {
          if (s.status === 'error') {
            s.status = 'pending';
            s.progress = 0;
            s.errorMsg = '';
            s.line = '等待重試...';
            found = true;
          }
        });
      });
    } else {
      if (t.status === 'error') {
        t.status = 'pending';
        t.progress = 0;
        t.errorMsg = '';
        t.line = '等待重試...';
        found = true;
      }
    }
  });

  if (found) {
    showToast('已將所有失敗/中止的任務重新加入佇列');
    processQueue();
  } else {
    showToast('目前沒有需要重試的任務');
  }
};

const cancelTask = async (id: number) => {
  let targetTask: DownloadTask | undefined;
  for (const item of tasks.value) {
    if (item.type === 'channel') {
      for (const pl of item.playlists) {
        const sub = pl.subTasks.find(s => s.id === id);
        if (sub) {
          targetTask = sub;
          break;
        }
      }
      if (targetTask) break;
    } else if (item.id === id) {
      targetTask = item as DownloadTask;
      break;
    }
  }

  if (!targetTask || targetTask.status !== 'downloading') return;
  targetTask.status = 'error';
  targetTask.errorMsg = '已手動中止下載';
  targetTask.line = '已手動中止下載';
  try {
    await DownloadService.cancelDownload();
  } catch (e) {
    console.warn('cancel error', e);
  }
};

const removeTaskDirect = (id: number) => {
  tasks.value.forEach(item => {
    if (item.type === 'channel') {
      item.playlists.forEach(pl => {
        pl.subTasks = pl.subTasks.filter(s => s.id !== id);
      });
      item.playlists = item.playlists.filter(pl => pl.subTasks.length > 0);
    }
  });
  tasks.value = tasks.value.filter(t => {
    if (t.type === 'channel') return t.playlists.length > 0;
    return t.id !== id;
  });
};

const removeTask = (id: number) => {
  if (confirmClearSingle.value) {
    showDialog({
      title: '確認清除紀錄',
      message: '確定要清除這筆任務紀錄嗎？\n(這只會清除畫面上的紀錄，不會刪除您下載的實體檔案)',
      showCancelButton: true,
    }).then(() => {
      removeTaskDirect(id);
    }).catch(() => {});
  } else {
    removeTaskDirect(id);
  }
};

const executeDeleteDownloadedFile = async (task: DownloadTask) => {
  try {
    await DownloadService.deleteMediaFile({ uri: task.mediaUri, path: task.path });
    removeTaskDirect(task.id);
    showToast('已刪除檔案');
  } catch (e: any) {
    reportError('刪除檔案', e);
  }
};

const deleteDownloadedFile = (task: DownloadTask) => {
  if (confirmDeleteSingle.value) {
    showDialog({
      title: '確認刪除',
      message: isTauri()
        ? '這將會從您的電腦中永久刪除這個檔案與下載紀錄，確定要刪除嗎？'
        : '這將會從您的手機中永久刪除這個檔案與下載紀錄，確定要刪除嗎？',
      showCancelButton: true,
    }).then(() => {
      executeDeleteDownloadedFile(task);
    }).catch(() => {});
  } else {
    executeDeleteDownloadedFile(task);
  }
};

const playVideo = async (task: DownloadTask) => {
  if (!task.mediaUri) {
    showToast('此為舊版下載，請重新下載以啟用播放功能');
    return;
  }
  try {
    const mimeType = task.isAudio ? 'audio/*' : 'video/*';
    await DownloadService.playVideo({ uri: task.mediaUri, mimeType });
  } catch (e: any) {
    const errStr = e.message || (typeof e === 'string' ? e : JSON.stringify(e)) || '未知錯誤';
    reportError('播放檔案', errStr);
    console.error('Play video error:', e);
  }
};

// ---- 投放到電視（cast-to-tv）----
// 只在 Android 手機模式出現：Windows 版沒有原生外掛；TV 模式下本機清單本來就隱藏。

const canCastToTv = !isTauri() && Capacitor.getPlatform() === 'android';

/** 上次投放的電視；下次按投放鈕直接連它，連不上才重新搜尋或讓使用者重選（design.md D6）。 */
const rememberedTv = storage.defineSetting<RememberedTv | null>('avd_cast_tv', null, {
  deserialize: (raw) => sanitizeRememberedTv(raw),
});

// 手錶通知的「電視記憶體」分類要問上次投放的電視（TVReceiver 與投放目標是同一台），
// 啟動時與位址改變時交給原生端（watch-notify D2）。
watch(() => rememberedTv.value?.host ?? '', (host) => {
  if (!canCastToTv) return;
  setWatchNotifySettings({ tvHost: host }).catch((e) => console.error('[watchNotify] 同步電視位址失敗', e));
}, { immediate: true });

/** 只聽聲音：電視只播聲音、畫面黑底（電視背光無法從外部關閉，改以音訊類型投放）。選擇會被記住。 */
const castAudioOnly = storage.defineSetting('avd_cast_audio_only', false);

/** 目前的投放狀態；沒有投放時為 null，控制面板據此顯示。 */
const castStatus = ref<CastStatus | null>(null);
/** 連線中（啟動電視播放器可能要數秒），期間不接受第二次投放。 */
const castConnecting = ref(false);
/** 最近一次投放的項目，「換電視」時用它在新電視上接著播。 */
const lastCastTask = ref<DownloadTask | null>(null);

const showTvPicker = ref(false);
const tvPickerDevices = ref<TvDevice[]>([]);
const tvPickerSearching = ref(false);
const tvPickerManualIp = ref('');
/** 選好電視後要投放的項目；從控制面板「換電視」進來時可能為 null。 */
const tvPickerTask = ref<DownloadTask | null>(null);

/** 拖曳進度條期間的位置；沒在拖時為 null，進度條跟著電視回報的進度走。 */
const castSeekDraft = ref<number | null>(null);
const castSeekable = computed(() => (castStatus.value?.duration ?? -1) > 0);
const castSliderMax = computed(() => (castSeekable.value ? Math.floor(castStatus.value!.duration) : 1));
const castSliderPosition = computed(() => {
  if (castSeekDraft.value !== null) return castSeekDraft.value;
  const t = castStatus.value?.currentTime ?? 0;
  return Math.min(Math.max(0, Math.floor(t)), castSliderMax.value);
});

const searchTvs = async () => {
  tvPickerSearching.value = true;
  try {
    tvPickerDevices.value = await discoverTvs(TV_DISCOVER_TIMEOUT_MS);
  } catch (e) {
    reportError('搜尋電視', castErrorOf(e).message);
  } finally {
    tvPickerSearching.value = false;
  }
};

const openTvPicker = (task: DownloadTask | null, devices?: TvDevice[]) => {
  tvPickerTask.value = task;
  tvPickerManualIp.value = '';
  showTvPicker.value = true;
  if (devices && devices.length) {
    tvPickerDevices.value = devices;
  } else {
    tvPickerDevices.value = [];
    void searchTvs();
  }
};

// ── 投放前的聲音檢查與轉換（OpenSpec cast-audio-aac D5） ──
// 電視的 Cast 播放器不支援杜比（E-AC-3／AC-3）：投放後只有畫面。投放前先檢查，問使用者要不要轉成 AAC。

type CastAudioChoice = 'convert' | 'direct' | 'cancel';

/** 對話框的三個畫面：ask 詢問、converting 轉換中、failed 轉換失敗。 */
const castAudioDialog = ref({
  show: false,
  stage: 'ask' as 'ask' | 'converting' | 'failed',
  title: '',
  codecLabel: '',
  progress: null as CastConvertProgress | null,
  failure: '',
  canCastOriginal: true,
});
/** 正在檢查、詢問或轉換：這段期間不接受另一次投放。 */
const castPreparing = ref(false);
let castAudioAnswer: ((choice: CastAudioChoice) => void) | null = null;

const castAudioDialogTitle = computed(() => {
  switch (castAudioDialog.value.stage) {
    case 'converting': return '正在轉換聲音';
    case 'failed': return '轉換失敗';
    default: return '電視可能沒有聲音';
  }
});

const answerCastAudio = (choice: CastAudioChoice) => {
  const resolve = castAudioAnswer;
  castAudioAnswer = null;
  resolve?.(choice);
};

/** 顯示對話框並等使用者選擇。 */
const askCastAudio = (patch: Partial<typeof castAudioDialog.value>): Promise<CastAudioChoice> =>
  new Promise((resolve) => {
    answerCastAudio('cancel'); // 上一個還沒回答的視為取消
    castAudioAnswer = resolve;
    castAudioDialog.value = { ...castAudioDialog.value, ...patch, show: true };
  });

const closeCastAudioDialog = () => {
  // 先離開「轉換中」再關閉：否則下面的 watch 會以為是使用者中途關掉而取消轉換
  castAudioDialog.value = { ...castAudioDialog.value, stage: 'ask', show: false };
};

const cancelCastAudioConvert = () => {
  void cancelCastConvert().catch((e) => console.warn('取消轉換失敗', e));
};

// 對話框被關掉（例如返回鍵）：等待回答的視為取消，轉換中則取消轉換
watch(() => castAudioDialog.value.show, (show) => {
  if (show) return;
  if (castAudioDialog.value.stage === 'converting') cancelCastAudioConvert();
  answerCastAudio('cancel');
});

/**
 * 投放前確認電視播得出聲音。回傳要投放的位置；使用者取消（或已有另一次投放在準備）時回 null。
 * 檢查本身不會失敗：讀不懂的檔案照常投放。
 */
const prepareCastUri = async (task: DownloadTask): Promise<string | null> => {
  if (castPreparing.value) return null;
  castPreparing.value = true;
  const original = task.mediaUri!;
  let progressHandle: PluginListenerHandle | null = null;
  try {
    const probe = await probeCastAudio(original);
    if (!probe.needsConvert) return original;
    // 先前轉好、但無法取代原檔而另外保存的：直接用它
    if (probe.cachedUri) return probe.cachedUri;

    const choice = await askCastAudio({
      stage: 'ask', title: task.title || '', codecLabel: probe.codecLabel, progress: null, failure: '',
    });
    if (choice === 'cancel') return null;
    if (choice === 'direct') return original;

    castAudioDialog.value = { ...castAudioDialog.value, stage: 'converting', progress: null, show: true };
    try {
      progressHandle = await onCastConvertProgress((p) => {
        if (castAudioDialog.value.stage === 'converting') castAudioDialog.value.progress = p;
      });
      return (await convertCastAudio(original)).uri;
    } catch (e) {
      const { code, message } = castErrorOf(e);
      if (code === 'CANCELLED') return null;
      try {
        errorLog.value = appendErrorEntry(errorLog.value, { time: Date.now(), context: '轉換聲音', message });
      } catch (err) {
        console.error('寫入錯誤日誌失敗', err);
      }
      const canCastOriginal = canCastOriginalAfter(code);
      const next = await askCastAudio({ stage: 'failed', failure: message, canCastOriginal });
      return next === 'direct' && canCastOriginal ? original : null;
    }
  } finally {
    void progressHandle?.remove();
    closeCastAudioDialog();
    castPreparing.value = false;
  }
};

/**
 * 投放到指定電視；成功時記住它。失敗時丟出原生端的錯誤，交給呼叫者決定是否重試。
 * uri 是 {@link prepareCastUri} 決定的投放位置（通常就是原檔）。
 */
const startCast = async (task: DownloadTask, tv: RememberedTv, uri: string) => {
  castConnecting.value = true;
  showLoadingToast({ message: `正在連線「${tv.name}」…`, forbidClick: false, duration: 0 });
  try {
    const status = await castToTv({
      host: tv.host,
      deviceName: tv.name,
      uri,
      title: task.title || '',
      audioOnly: castAudioOnly.value,
    });
    rememberedTv.value = { udn: tv.udn, name: tv.name, host: tv.host };
    lastCastTask.value = task;
    castStatus.value = status;
  } finally {
    castConnecting.value = false;
    closeToast();
  }
};

/** 回報投放失敗；使用者自己按停止造成的取消不算失敗。 */
const reportCastFailure = (e: unknown) => {
  const { code, message } = castErrorOf(e);
  if (code === 'CANCELLED') return;
  reportError('投放到電視', message);
};

const castVideo = async (task: DownloadTask) => {
  if (!task.mediaUri) {
    showToast('此為舊版下載，請重新下載以啟用播放功能');
    return;
  }
  if (castConnecting.value || castPreparing.value) return;
  const tv = rememberedTv.value;
  if (!tv) {
    openTvPicker(task);
    return;
  }
  const uri = await prepareCastUri(task);
  if (!uri) return;
  try {
    await startCast(task, tv, uri);
  } catch (e) {
    const { code } = castErrorOf(e);
    if (!shouldRediscover(code)) {
      reportCastFailure(e);
      return;
    }
    // 連不上：電視可能換了 IP（熱點重開後常見），以 UDN 重新找它
    showLoadingToast({ message: '找不到電視，重新搜尋中…', forbidClick: false, duration: 0 });
    let devices: TvDevice[] = [];
    try {
      devices = await discoverTvs(TV_DISCOVER_TIMEOUT_MS);
    } catch (err) {
      console.error('重新搜尋電視失敗', err);
    } finally {
      closeToast();
    }
    const found = findRememberedTv(devices, tv);
    if (found && found.host !== tv.host) {
      try {
        await startCast(task, { udn: found.udn, name: found.name, host: found.host }, uri);
        return;
      } catch (err) {
        reportCastFailure(err);
        return;
      }
    }
    showToast({ message: `連不上「${tv.name}」，請確認電視已開機，或改選其他電視`, duration: 4000 });
    openTvPicker(task, devices);
  }
};

/** 已錄影片投影到電視：沿用下載影片的投放流程（記住的電視、找不到時重新搜尋、控制面板）。 */
const castRecording = async (item: RecordingItem) => {
  const target = recordingCastTarget(item);
  showRecordings.value = false; // 關掉清單，投放控制面板才看得到
  await castVideo({
    id: -1,
    url: '',
    title: target.title,
    status: 'done',
    progress: 100,
    eta: '',
    line: '',
    path: '',
    errorMsg: '',
    mediaUri: target.mediaUri,
    isAudio: false,
  } as unknown as DownloadTask);
};

const chooseTv = async (tv: RememberedTv) => {
  showTvPicker.value = false;
  const task = tvPickerTask.value;
  tvPickerTask.value = null;
  if (!task) {
    // 從控制面板「換電視」進來、但沒有可接著播的項目：只換記住的電視
    rememberedTv.value = { udn: tv.udn, name: tv.name, host: tv.host };
    showToast(`之後投放到「${tv.name}」`);
    return;
  }
  const uri = await prepareCastUri(task);
  if (!uri) return;
  try {
    await startCast(task, tv, uri);
  } catch (e) {
    reportCastFailure(e);
  }
};

const chooseManualTv = () => {
  const ip = tvPickerManualIp.value.trim();
  if (!isValidIpv4(ip)) {
    showToast('請輸入電視的 IP，例如 192.168.1.20');
    return;
  }
  void chooseTv({ udn: '', name: ip, host: ip });
};

const toggleCastPause = async () => {
  const s = castStatus.value;
  if (!s) return;
  const pausing = s.playerState !== 'PAUSED';
  try {
    if (pausing) await pauseCast();
    else await resumeCast();
    // 先反映在畫面上，電視的狀態回報隨後會校正
    castStatus.value = { ...s, playerState: pausing ? 'PAUSED' : 'PLAYING' };
  } catch (e) {
    reportCastFailure(e);
  }
};

/** 拖曳音量條期間的百分比；沒在拖時為 null，音量條跟著電視回報的音量走（遙控器調整也會反映）。 */
const castVolumeDraft = ref<number | null>(null);
const castVolumeKnown = computed(() => volumeToPercent(castStatus.value?.volume ?? -1) >= 0);
const castVolumePercent = computed(() => {
  if (castVolumeDraft.value !== null) return castVolumeDraft.value;
  return Math.max(0, volumeToPercent(castStatus.value?.volume ?? -1));
});

const onCastVolumeInput = (value: number) => {
  castVolumeDraft.value = value;
};

const onCastVolumeChange = async (value: number) => {
  castVolumeDraft.value = value;
  const level = percentToVolume(value);
  try {
    await setCastVolume(level);
    if (castStatus.value) castStatus.value = { ...castStatus.value, volume: level };
  } catch (e) {
    reportCastFailure(e);
  }
  castVolumeDraft.value = null;
};

const toggleCastMute = async () => {
  const s = castStatus.value;
  if (!s) return;
  const next = !s.muted;
  try {
    await setCastMuted(next);
    if (castStatus.value) castStatus.value = { ...castStatus.value, muted: next };
  } catch (e) {
    reportCastFailure(e);
  }
};

/** 切換只聽聲音／顯示畫面；電視從目前位置接續播放，並記住這個選擇。 */
const toggleCastAudioOnly = async () => {
  const s = castStatus.value;
  if (!s) return;
  const next = !s.audioOnly;
  try {
    const status = await setCastAudioOnly(next);
    castAudioOnly.value = next;
    if (castStatus.value) castStatus.value = { ...castStatus.value, ...status, audioOnly: next };
  } catch (e) {
    reportCastFailure(e);
  }
};

/** 跳到指定位置；先反映在畫面上，電視的狀態回報隨後會校正。 */
const seekCastTo = async (target: number) => {
  const s = castStatus.value;
  if (!s) return;
  const position = clampSeekTarget(target, s.duration);
  try {
    await seekCast(position);
    if (castStatus.value) castStatus.value = { ...castStatus.value, currentTime: position };
  } catch (e) {
    reportCastFailure(e);
  }
};

const seekCastBy = (deltaSeconds: number) => {
  const s = castStatus.value;
  if (!s) return;
  void seekCastTo(s.currentTime + deltaSeconds);
};

const onCastSliderInput = (value: number) => {
  castSeekDraft.value = value;
};

const onCastSliderChange = async (value: number) => {
  castSeekDraft.value = value;
  await seekCastTo(value);
  castSeekDraft.value = null;
};

const stopTvCast = async () => {
  try {
    await stopCast();
  } catch (e) {
    reportCastFailure(e);
  }
  castStatus.value = null;
};

const changeCastTv = () => {
  openTvPicker(lastCastTask.value);
};

let castStatusHandle: PluginListenerHandle | null = null;

onMounted(async () => {
  if (!canCastToTv) return;
  try {
    castStatusHandle = await onCastStatus((s) => {
      if (s.ended) {
        castStatus.value = null;
        if (s.error && s.message) reportError('投放到電視', s.message);
        else if (s.message) showToast(s.message);
        return;
      }
      castStatus.value = s;
    });
    // 畫面重建（例如從通知列回到 App）時取回進行中的投放
    const current = await getCastState();
    if (current.active) castStatus.value = current;
  } catch (e) {
    console.error('投放狀態監聽失敗', e);
  }
});

onUnmounted(() => {
  castStatusHandle?.remove();
  castStatusHandle = null;
});

// 螢幕錄影（F8）：錯誤走既有的 reportError（寫入錯誤紀錄並顯示 Toast）
// 手機螢幕錄影（Android）：與上面的 Windows 版互斥，各自只在自己的平台啟用
const recordMaxMinutes = storage.defineSetting('avd_record_max_minutes', 0);
const recordDelaySec = storage.defineSetting('avd_record_delay_sec', 0);
const recordAudio = storage.defineSetting('avd_record_audio', false); // 舊版開關（麥克風），只用來決定新設定的預設值
const recordAudioMode = storage.defineSetting('avd_record_audio_mode', recordAudio.value ? 'mic' : 'off');
const recordMute = storage.defineSetting('avd_record_mute', false);
const recordMuteLock = storage.defineSetting('avd_record_mute_lock', false);
const recordStartAt = storage.defineSetting('avd_record_start_at', '');
const androidRec = useAndroidScreenRecord({
  onError: (message) => reportError('螢幕錄影', message),
  onSaved: () => { recordStartAt.value = ''; },
  getTimeSettings: () => ({ maxMinutes: recordMaxMinutes.value, delaySec: recordDelaySec.value, audio: recordAudioMode.value, mute: recordMute.value, lockVolume: recordMuteLock.value, startAt: recordStartAt.value }),
});
const screenRec = useScreenRecorder({ onError: (message) => reportError('螢幕錄影', message) });

const openDownloadFolder = async () => {
  await DownloadService.openDownloadFolder();
};

const driveToken = storage.defineSetting('avd_drive_token', '');
const driveTokenInput = ref(driveToken.value);
const showTokenModal = ref(false);

const openOAuthPage = async () => {
  const authUrl = 'https://developers.google.com/oauthplayground/#step1&scopes=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file';
  if (isTauri()) {
    try {
      await openShell(authUrl);
    } catch (e) {
      showToast('無法開啟瀏覽器');
      console.error('Failed to open browser', e);
    }
  } else {
    window.open(authUrl, '_system');
  }
};

const saveDriveToken = () => {
  driveToken.value = driveTokenInput.value.trim();
  showToast('Google 雲端帳號連結成功！已開啟進度模式');
};

const uploadToDrive = async (task: DownloadTask) => {
  if (!task.mediaUri) {
    showToast('此為舊版下載，請重新下載以啟用雲端備份功能');
    return;
  }

  const mimeType = task.isAudio ? 'audio/mpeg' : 'video/mp4';

  // 如果沒有設定 Token，自動降級為免登入的「Google Drive 原廠 App 直接上傳」
  if (!driveToken.value) {
    if (isTauri()) {
      showToast('Windows 版無內建 Google Drive APP，請先點擊上方「連結 Google 帳號」取得權限');
      return;
    }
    try {
      showToast('喚起 Google Drive App 上傳中...');
      await DownloadService.uploadToGoogleDrive({ uri: task.mediaUri, mimeType });
    } catch (e: any) {
      reportError('備份頻道清單', e);
    }
    return;
  }

  // 若有設定 Token，啟用 0%~100% 實時進度上傳
  task.uploadStatus = 'uploading';
  task.uploadProgress = 0;
  task.uploadErrorMsg = '';

  try {
    const fileName = (task.title ? task.title.replace(/[\/\\:*?"<>|]/g, '_') : ('AVD_' + task.id)) + (task.isAudio ? '.mp3' : '.mp4');
    await DownloadService.directUploadToDrive({
      taskId: task.id,
      uri: task.mediaUri,
      fileName,
      mimeType,
      accessToken: driveToken.value
    });
    task.uploadStatus = 'success';
    task.uploadProgress = 100;
    showToast('雲端硬碟備份成功！');
  } catch (e: any) {
    task.uploadStatus = 'error';
    task.uploadErrorMsg = String(e.message || e);
    reportError('雲端備份', task.uploadErrorMsg);
  }
};

const executeClearCompleted = () => {
  tasks.value = tasks.value.filter(t => t.status === 'pending' || t.status === 'downloading');
};

const clearCompleted = () => {
  if (confirmClearAll.value) {
    showDialog({
      title: '清除紀錄',
      message: '確定要清除列表中「已完成」的任務紀錄嗎？\n(這只會清除畫面上的紀錄，不會刪除您下載的實體檔案)',
      showCancelButton: true,
    }).then(() => {
      executeClearCompleted();
    }).catch(() => {});
  } else {
    executeClearCompleted();
  }
};

const executeDeleteAllFiles = async () => {
  let successCount = 0;
  const tasksToDelete: DownloadTask[] = [];
  for (const t of tasks.value) {
    if (t.type === 'channel') {
      for (const pl of t.playlists) {
        pl.subTasks.filter(s => s.status === 'success').forEach(s => tasksToDelete.push(s));
      }
    } else if (t.status === 'success') {
      tasksToDelete.push(t as DownloadTask);
    }
  }

  for (const task of tasksToDelete) {
    try {
      await DownloadService.deleteMediaFile({ uri: task.mediaUri, path: task.path });
      removeTaskDirect(task.id);
      successCount++;
    } catch (e) {
      console.error('Failed to delete file', e);
    }
  }
  showToast(`已成功刪除 ${successCount} 個檔案`);
};

const deleteAllFiles = () => {
  if (confirmDeleteAll.value) {
    showDialog({
      title: '確認刪除全部',
      message: isTauri()
        ? '這將會從電腦中徹底刪除「所有已完成下載」的影音檔案，確定要刪除嗎？'
        : '這將會從手機中徹底刪除「所有已完成下載」的影音檔案，確定要刪除嗎？',
      showCancelButton: true,
    }).then(() => {
      executeDeleteAllFiles();
    }).catch(() => {});
  } else {
    executeDeleteAllFiles();
  }
};

const checkSharedUrl = async () => {
  try {
    const result = await DownloadService.getSharedUrl();
    if (result && result.url) {
      const urlMatch = result.url.match(/(https?:\/\/[^\s]+)/);
      if (urlMatch) {
        addTask(urlMatch[0]);
      }
    }
  } catch (e) {
    console.error("Error checking shared url", e);
  }
};

// 啟動時檢查
checkSharedUrl();

const showQrModal = ref(false); // Can be removed later
const localServerUrl = ref('');
const localMdnsUrl = ref('');

const toggleLocalServer = () => {
  if (serverStatus.value.isActive) {
    stopLocalServer();
  } else {
    startLocalServer();
  }
};

const startLocalServer = async () => {
  try {
    const res = await DownloadService.startLocalServer();
    if (res && res.url) {
      localServerUrl.value = res.url;
      localMdnsUrl.value = res.mdnsUrl || '';
      serverStatus.value.isActive = true;
      serverStatus.value.ip = res.url;
    } else {
      showToast('無法取得區域網路 IP');
    }
  } catch (e: any) {
    const msg = typeof e === 'string' ? e : (e.message || JSON.stringify(e));
    reportError('啟動快傳服務', msg);
  }
};

const stopLocalServer = async () => {
  try {
    await DownloadService.stopLocalServer();
    serverStatus.value.isActive = false;
    serverStatus.value.uploadSpeedBps = 0;
  } catch (e) {
    console.warn("Failed to stop local server", e);
  }
};

onUnmounted(() => {
  if (showQrModal.value) {
    stopLocalServer();
  }
  networkStatus.stop();
});

// 從背景返回時檢查
App.addListener('appStateChange', ({ isActive }: { isActive: boolean }) => {
  if (isActive) {
    checkSharedUrl();
    // 部分 Android 版本的 WebView 在回到前景時不可靠觸發 visibilitychange，
    // 在此補一次手動刷新作為保險（見 useNetworkStatus 內建的可見性監聽為主要來源）。
    networkStatus.recheck();
    // 從系統藍牙或無障礙設定回來：車機連線與自動點選的狀態可能變了
    void loadCarBluetooth();
    // 從 VLC 等外部播放器回來：電台可能已被停止，快捷鈕要回到播放圖示
    void refreshRadioStatus();
    // 切回 App 也檢查更新（app-auto-update D3）：改版後打開手機就能看到新版
    if (shouldCheckOnResume({
      enabled: updateCheckOnStartup.value,
      lastCheckAt: lastUpdateCheckAt,
      now: Date.now(),
      busy: showUpdateModal.value || isUpdating.value,
    })) {
      void checkUpdateOnStartup();
    }
  }
});

// 註冊進度監聽
DownloadService.addListener('downloadProgress', (info: any) => {
  let currentTask: DownloadTask | undefined;
  for (const t of tasks.value) {
    if (t.type === 'channel') {
      for (const pl of t.playlists) {
        const sub = pl.subTasks.find(s => s.status === 'downloading');
        if (sub) {
          currentTask = sub;
          break;
        }
      }
      if (currentTask) break;
    } else if (t.status === 'downloading') {
      currentTask = t as DownloadTask;
      break;
    }
  }
  if (currentTask) {
    if (info.cancelled) {
      // 使用者主動中止
      currentTask.status = 'error';
      currentTask.errorMsg = '已中止下載';
      currentTask.line = '已中止下載';
      isProcessingQueue.value = false;
      return;
    }
    currentTask.progress = Math.round(info.progress || 0);
    if (info.eta) currentTask.eta = info.eta;
    if (info.speed) currentTask.speed = info.speed;
    if (info.line) currentTask.line = info.line;
    if (info.title || info.publishTimeStr || info.channelPrefix) {
      if (info.title) currentTask.rawTitle = info.title;
      if (info.publishTimeStr && !currentTask.publishTimeStr) currentTask.publishTimeStr = info.publishTimeStr;
      if (info.channelPrefix && !currentTask.channelPrefix) currentTask.channelPrefix = info.channelPrefix;

      if (!currentTask.publishTimeStr && currentTask.title) {
        const timeMatch = currentTask.title.match(/\s*(\(\d{4}\/\d{2}\/\d{2}[^\)]*\))$/);
        if (timeMatch) currentTask.publishTimeStr = timeMatch[1].replace(/[()]/g, '').trim();
      }
      if (!currentTask.channelPrefix && currentTask.title) {
        const prefixMatch = currentTask.title.match(/^\[([^\]]+)\]/);
        if (prefixMatch) currentTask.channelPrefix = prefixMatch[1].trim();
      }

      currentTask.title = buildTaskDisplayTitle(
        currentTask.rawTitle || currentTask.title || '',
        currentTask.channelPrefix,
        currentTask.publishTimeStr
      );
    }

  }
});

// 註冊雲端上傳進度監聽
DownloadService.addListener('driveUploadProgress', (info: any) => {
  let task: DownloadTask | undefined;
  for (const t of tasks.value) {
    if (t.type === 'channel') {
      for (const pl of t.playlists) {
        const sub = pl.subTasks.find(s => s.id === info.taskId);
        if (sub) {
          task = sub;
          break;
        }
      }
      if (task) break;
    } else if (t.id === info.taskId) {
      task = t as DownloadTask;
      break;
    }
  }
  if (task) {
    task.uploadStatus = 'uploading';
    task.uploadProgress = Math.min(100, Math.max(0, info.progress || 0));
  }
});

</script>

<style scoped>
.app-container {
  min-height: 100vh;
  background-color: #f8fafc;
}
.ns-spinner {
  width: 9px;
  height: 9px;
  border: 2px solid #94a3b8;
  border-top-color: transparent;
  border-radius: 50%;
  animation: ns-spin 0.8s linear infinite;
  display: inline-block;
}
@keyframes ns-spin {
  to { transform: rotate(360deg); }
}
.content {
  padding: 20px;
}
.header {
  text-align: center;
  margin-bottom: 25px;
}
:deep(.van-nav-bar__title) {
  max-width: 100% !important;
  width: calc(100% - 32px);
}
.nav-title-container {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  gap: 8px;
}
.nav-title-text {
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
  white-space: nowrap;
}
.nav-mp3-checkbox {
  font-size: 12px;
  font-weight: normal;
  white-space: nowrap;
}
.nav-version-text {
  font-size: 10px;
  color: #94a3b8;
  white-space: nowrap;
}
.download-form {
  margin-bottom: 25px;
}
.submit-btn-wrapper {
  margin: 20px 16px 0;
}
.options-wrapper {
  margin: 14px 16px 0;
}
.drive-btn-wrapper {
  margin: 12px 16px 0;
}
.drive-auth-btn {
  font-size: 13px;
  height: 42px;
  line-height: 42px;
  white-space: nowrap;
  box-shadow: 0 2px 6px rgba(0,0,0,0.05);
}
.queue-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin: 10px 5px 15px;
}
.queue-header h3 {
  margin: 0;
  font-size: 16px;
  color: #0f172a;
}
.task-list {
  display: flex;
  flex-direction: column;
  gap: 15px;
}
.task-card {
  background: white;
  border-radius: 12px;
  padding: 16px;
  box-shadow: 0 2px 8px rgba(0,0,0,0.04);
  border-left: 4px solid #e2e8f0;
  transition: all 0.3s ease;
}
.task-card.status-pending { border-left-color: #64748b; }
.task-card.status-downloading { border-left-color: #0f172a; }
.task-card.status-success { border-left-color: #64748b; }
.task-card.status-error { border-left-color: #64748b; }

.task-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 12px;
  gap: 10px;
}

.quality-badge {
  display: inline-block;
  background-color: #64748b;
  color: white;
  padding: 0px 4px;
  border-radius: 4px;
  font-size: 10px;
  font-weight: bold;
  margin-left: 0;
  vertical-align: middle;
  white-space: nowrap;
}
.quality-4K { background-color: #64748b; }
.quality-1080p { background-color: #64748b; }
.quality-720p { background-color: #64748b; }
.quality-480p { background-color: #64748b; }
.quality-badge[class*='kbps'], .quality-MP3 { background-color: #64748b; }

.task-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.remove-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #f8fafc;
  color: #94a3b8;
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  transition: all 0.2s;
}
.remove-btn:active {
  background: #64748b;
  color: white;
}
.task-url {
  font-size: 11px;
  color: #94a3b8;
  word-break: break-all;
  line-height: 1.3;
  flex: 1;
}
.task-title-group {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.task-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
  word-break: break-all;
  line-height: 1.35;
}
.progress-wrapper {
  margin-bottom: 12px;
}
.progress-info {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #64748b;
  margin-bottom: 8px;
}
.action-log {
  margin-top: 10px;
  padding: 8px 10px;
  background-color: #f8fafc;
  border-radius: 6px;
  font-size: 11px;
  color: #64748b;
  max-height: 100px;
  overflow-y: auto;
  word-break: break-all;
}
.task-footer {
  margin-top: 12px;
  font-size: 12px;
  color: #64748b;
  font-weight: 500;
  word-break: break-all;
}
.success-action {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  /* 三級子項的這一列（品質、檔案大小加四顆字元按鈕）在手機寬度下放不進卡片：
     內容約需 270px，而 360px 的畫面扣掉三層巢狀縮排後只剩約 220px。
     少了這行，最右側的刪檔鍵會被擠出卡片邊界，看不到也按不到 */
  flex-wrap: wrap;
}
/* 空間不足時先由左側的資訊讓出（可收縮、可換行），而非把按鈕推出邊界 */
.footer-meta {
  min-width: 0;
  flex-wrap: wrap;
}
/*
  廣播鬧鐘的卡片：時間為第一層，展開後是星期與頻道（design.md D9／D14）。
  與 .success-action 同樣的道理：任何一列在窄畫面上放不下就換行，不擠出邊界。
*/
.radio-alarm-card {
  padding: 8px 0;
  border-bottom: 1px solid #e2e8f0;
}
.radio-alarm-card:last-of-type {
  border-bottom: none;
}
.radio-alarm-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}
.radio-alarm-time {
  /* 看起來是文字，實際是可點的控制項；padding 維持可觸控範圍（visual-language） */
  border: none;
  background: transparent;
  padding: 4px 0;
  margin: 0;
  font-size: 22px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
  cursor: pointer;
}
.radio-alarm-summary {
  font-size: 11px;
  color: #94a3b8;
}
.radio-alarm-head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  margin-left: auto;
}
.radio-alarm-duration {
  font-size: 12px;
  color: #64748b;
  font-variant-numeric: tabular-nums;
}
.radio-alarm-chevron {
  /* 視覺上只是一個小箭頭，可觸控範圍維持 32px（MIN_TOUCH_TARGET_PX） */
  width: 32px;
  height: 32px;
  border: none;
  background: transparent;
  color: #64748b;
  font-size: 11px;
  padding: 0;
  cursor: pointer;
}
.radio-alarm-body {
  margin-top: 8px;
  padding-left: 8px;
  border-left: 2px dashed #e2e8f0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.radio-alarm-field {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.radio-alarm-label {
  font-size: 12px;
  color: #64748b;
  width: 32px;
  flex-shrink: 0;
}
.radio-weekdays {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}
.radio-weekday {
  /* 七顆各 32px 是可觸控範圍的下限（MIN_TOUCH_TARGET_PX），視覺上只是一個字 */
  width: 32px;
  height: 32px;
  border: 1px solid #e2e8f0;
  border-radius: 50%;
  background: transparent;
  color: #64748b;
  font-size: 12px;
  padding: 0;
  cursor: pointer;
}
.radio-weekday--on {
  background: #0f172a;
  border-color: #0f172a;
  color: #ffffff;
}
.radio-channel-item + .radio-channel-item {
  border-top: 1px solid #e2e8f0;
}
.radio-channel-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
}
.radio-voice-list {
  max-height: 50vh;
  overflow-y: auto;
}
.radio-voice-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 4px;
  border-bottom: 1px solid #e2e8f0;
  cursor: pointer;
}
.radio-voice-row:last-of-type {
  border-bottom: none;
}
.radio-voice-row--on {
  background: #f8fafc;
}
.radio-channel-files {
  margin: 0;
  padding-left: 20px;
  font-size: 12px;
  color: #64748b;
  line-height: 1.7;
  max-height: 40vh;
  overflow-y: auto;
  word-break: break-all;
}
/* 鬧鐘卡片裡的頻道單選：長名稱截斷，不讓一個頻道把整列撐開 */
.radio-channel-option .van-radio__label {
  max-width: 150px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.car-schedule-item {
  padding: 8px 0;
  border-bottom: 1px solid #f1f5f9;
}
.car-schedule-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
}
.car-schedule-time {
  border: none;
  background: transparent;
  font-size: 16px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: #0f172a;
  padding: 4px 2px;
  cursor: pointer;
}
.car-schedule-time--off {
  color: #94a3b8;
}
.car-schedule-window {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}
.car-schedule-dash {
  color: #94a3b8;
  font-size: 16px;
}
.car-schedule-next-day {
  font-size: 10px;
  color: #94a3b8;
  margin-left: 2px;
}
.car-schedule-remove {
  border: none;
  background: transparent;
  color: #94a3b8;
  font-size: 20px;
  line-height: 1;
  padding: 4px 6px;
  cursor: pointer;
}
.radio-advanced-toggle {
  display: block;
  width: 100%;
  margin-top: 10px;
  padding: 6px 0;
  border: none;
  background: transparent;
  color: #94a3b8;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}
.radio-advanced {
  padding-left: 8px;
  border-left: 2px dashed #e2e8f0;
}
.save-path {
  flex: 1;
}
.upload-wrapper {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed #e2e8f0;
}
.footer-buttons {
  display: flex;
  gap: 6px;
  /* 按鈕列 MUST NOT 被壓縮：可觸控範圍是規格下限（MIN_TOUCH_TARGET_PX），
     空間不足時整列換行，不縮小任何一顆 */
  flex-shrink: 0;
  /* 換行後仍靠右，維持與未換行時相同的位置關係 */
  margin-left: auto;
}
.version-text {
  text-align: center;
  margin-top: 30px;
  font-size: 12px;
  color: #94a3b8;
}

/* Android TV 模式與 D-Pad 遙控器焦點發光放大樣式 */
.tv-mode {
  font-size: 16px !important;
}

.tv-mode button:focus,
.tv-mode button:focus-visible,
.tv-mode input:focus,
.tv-mode a:focus,
.tv-mode .task-card:focus,
.tv-mode .sub-task-item:focus,
.tv-mode .van-button:focus,
.tv-mode .van-button:focus-visible {
  outline: 3px solid #64748b !important;
  box-shadow: 0 0 12px rgba(59, 130, 246, 0.7) !important;
  transform: scale(1.04);
  transition: all 0.15s ease-in-out;
  z-index: 10;
}

/* 頂部 8 顆操作按鈕統一等寬等高置中樣式 */
.top-ctrl-btn {
  /* 寬度可縮（最寬 70px）：第一排多了「連線車機」、左側有中廣快捷鈕時，窄螢幕不會擠出畫面 */
  flex: 1 1 0 !important;
  min-width: 0 !important;
  max-width: 70px !important;
  height: 30px !important;
  padding: 0 !important;
  font-size: 12px !important;
  display: inline-flex !important;
  align-items: center !important;
  justify-content: center !important;
  white-space: nowrap !important;
  border-radius: 999px !important;
  border: 1px solid #e2e8f0 !important;
  color: #0f172a !important;
  background-color: #ffffff !important;
  transition: all 0.2s ease !important;
}
.top-ctrl-btn .van-button__content {
  justify-content: center !important;
  width: 100% !important;
}
.top-ctrl-btn .van-icon {
  font-size: 13px !important;
  margin-right: 2px !important;
}
.top-ctrl-btn:hover {
  background-color: #f8fafc !important;
  border-color: #e2e8f0 !important;
}
.top-ctrl-btn:active {
  background-color: #f8fafc !important;
}
/* 當功能處於啟用狀態時的精緻主色高亮 (如: 音訊模式開啟、頻道有追蹤、快傳中) */
.top-ctrl-btn.btn-active {
  border-color: #0f172a !important;
  color: #0f172a !important;
  background-color: #f8fafc !important;
  font-weight: 500 !important;
}
</style>

<!--
  非 scoped：對話框是 teleport 到 body 的第三方元件，且這條規則本來就該對
  全部對話框生效。
-->
<style>
/*
  Vant 的對話框只有在使用 message 屬性時才會捲動（.van-dialog__message 自帶
  max-height 與 overflow-y）。改用預設插槽放自訂內容時兩者都沒有，而
  .van-dialog 本身是 overflow: hidden —— 內容一超過畫面就**直接被切掉**，
  使用者完全拉不動。偏好設定加了早報鬧鐘之後正是這個情況。

  補上與 Vant 自己的 message 版本同一套行為：給高度上限並允許捲動。
  標題與底部按鈕維持固定，只有中間的內容捲。
*/
.van-dialog__content {
  max-height: 65vh;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
</style>
