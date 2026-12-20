package com.mattpocock.avd.tvreceiver;

/**
 * 記憶體的環狀紀錄（OpenSpec tv-memory-monitor design.md D8）：每分鐘一筆，保留該分鐘最低的可用量與最差的狀態。
 *
 * 三個固定大小的陣列，記錄時不配置物件；不寫檔。監控執行緒寫入、交握執行緒讀取，以 synchronized 保護。
 * 純 Java，以 JUnit 測試。
 */
final class MemHistory {

    private final int capacity;
    /** Unix 分鐘（毫秒 / 60000）。 */
    private final long[] minute;
    private final short[] avail;
    private final byte[] level;
    /** 下一筆寫入的位置。 */
    private int head;
    private int size;

    MemHistory(int capacity) {
        this.capacity = Math.max(1, capacity);
        minute = new long[this.capacity];
        avail = new short[this.capacity];
        level = new byte[this.capacity];
    }

    synchronized int size() {
        return size;
    }

    private int indexFromNewest(int i) {
        return ((head - 1 - i) % capacity + capacity) % capacity;
    }

    /** 記錄一次取樣：與最新一筆同一分鐘則合併（較低的可用量、較差的狀態），否則新增（滿了覆蓋最舊的）。 */
    synchronized void record(long wallMs, int availMb, int lvl) {
        long m = wallMs / 60_000;
        short a = (short) Math.max(0, Math.min(Short.MAX_VALUE, availMb));
        if (size > 0) {
            int last = indexFromNewest(0);
            if (minute[last] == m) {
                if (a < avail[last]) avail[last] = a;
                if (lvl > level[last]) level[last] = (byte) lvl;
                return;
            }
        }
        minute[head] = m;
        avail[head] = a;
        level[head] = (byte) lvl;
        head = (head + 1) % capacity;
        if (size < capacity) size++;
    }

    /** 由新到舊第 i 筆的 {Unix 秒, 可用 MB, 狀態}；超出範圍回傳 null（測試用）。 */
    synchronized long[] get(int i) {
        if (i < 0 || i >= size) return null;
        int idx = indexFromNewest(i);
        return new long[]{minute[idx] * 60, avail[idx], level[idx]};
    }

    /**
     * 把最近 minutes 分鐘（含目前這一分鐘）的紀錄由舊到新複製進呼叫端的陣列（等待畫面的折線圖，tv-memory-panel D4），
     * 不配置物件；回傳筆數（不超過陣列長度）。
     */
    synchronized int copyRecent(long nowWallMs, int minutes, long[] minuteOut, int[] availOut, byte[] levelOut) {
        long from = nowWallMs / 60_000 - minutes + 1;
        int max = Math.min(minutes, Math.min(minuteOut.length, Math.min(availOut.length, levelOut.length)));
        int count = 0;
        while (count < size && count < max && minute[indexFromNewest(count)] >= from) count++;
        for (int i = 0; i < count; i++) {
            int idx = indexFromNewest(count - 1 - i);
            minuteOut[i] = minute[idx];
            availOut[i] = avail[idx];
            levelOut[i] = level[idx];
        }
        return count;
    }

    /**
     * 以 JSON 陣列 [[Unix 秒, 可用 MB], ...]（由舊到新）寫出最近 minutes 分鐘（含目前這一分鐘）的紀錄。
     */
    synchronized void appendRecentJson(StringBuilder sb, long nowWallMs, int minutes) {
        long from = nowWallMs / 60_000 - minutes + 1;
        int count = 0;
        while (count < size && count < minutes && minute[indexFromNewest(count)] >= from) count++;
        sb.append('[');
        for (int i = count - 1; i >= 0; i--) {
            int idx = indexFromNewest(i);
            sb.append('[').append(minute[idx] * 60).append(',').append(avail[idx]).append(']');
            if (i > 0) sb.append(',');
        }
        sb.append(']');
    }
}
