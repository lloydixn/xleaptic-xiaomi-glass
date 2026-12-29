package io.github.xleaptic.protocol;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T17 代码段：手动测量协议（已确认口径）。
 *
 * <ul>
 *   <li>开始：0x69，payload {@code [type, 0, 0]}</li>
 *   <li>停止：0x6A，payload {@code [type, 0, 0]}</li>
 *   <li>应答：{@code frame[1]=type}、{@code frame[2]=status}、{@code frame[3..]}=数据</li>
 *   <li>type：1 心率 / 3 血氧 / 8 压力 / 10 HRV / 11 体温 / 12 一键单包多指标</li>
 *   <li>status != 0 判失败；type12 仅解析已确认的心率、HRV、压力、体温，其余未知字段不显示不猜</li>
 * </ul>
 *
 * <p>T21：逐项独立判定。values 只收录有效正值；0 值与异常体温只剔除对应项，
 * 不连带同帧其它有效指标（0/异常不成功）。结果候选帧由 RingClient 静默窗口
 * {@link #SETTLE_MS} 收尾，逐帧原始数据由 ManualMeasureLog 记录。
 */
public final class ManualMeasureProtocol {
    private ManualMeasureProtocol() {}

    public static final int OPCODE_START = 0x69;
    public static final int OPCODE_STOP = 0x6A;

    public static final int TYPE_HEART_RATE = 1;
    public static final int TYPE_SPO2 = 3;
    public static final int TYPE_PRESSURE = 8;
    public static final int TYPE_HRV = 10;
    public static final int TYPE_TEMPERATURE = 11;
    public static final int TYPE_ONE_CLICK = 12;

    public static final String FAIL_MESSAGE = "测量失败请重试";
    public static final long DEFAULT_TIMEOUT_MS = 60_000L;
    /** 停止包防抖窗口：同一 type 在该窗口内重复触发停止时只发送一次。 */
    public static final long STOP_DEBOUNCE_MS = 1_000L;
    /**
     * T21：结果候选帧后的静默收尾窗口。收到含可判读数据的 0x69 应答后不立即下结论，
     * 静默等待该窗口；期间若有后续帧到达则滑动窗口，以最后一帧为准，窗口结束才发停止包并回报。
     * 全 0 确认/进度帧不算候选帧，继续等待真实结果或 60s 超时。
     */
    public static final long SETTLE_MS = 1_000L;

    public static final String KEY_HEART_RATE = "heart_rate";
    public static final String KEY_SPO2 = "spo2";
    public static final String KEY_PRESSURE = "pressure";
    public static final String KEY_HRV = "hrv";
    public static final String KEY_TEMPERATURE = "temperature";

    /**
     * 手动测温换算按真机终帧与 Lux 日志分析、taylor 2026-12-29 15:21 指示：
     * {@code temperature = (raw + 200) / 10.0}，type11 的 p2 与 type12 的 p7 相同。
     * 原版手动路径 {@code RingBleHealthHostPayload.t} 是 {@code raw / 10.0}，没有 +200；
     * {@code (v + 200) / 10} 出现在历史同步 {@code LargeDataHandler.x0}。本次按真机帧改为带偏移。
     * 有效区间仍取原版 {@code FlutterRingChannel.k0}：严格大于 20 且严格小于 50。
     * 越界不作为成功值，只记录原始帧与 rawTemperature。
     */
    public static final double TEMPERATURE_MIN_C = 20.0;
    public static final double TEMPERATURE_MAX_C = 50.0;

    /** 手动测温：{@code (raw + 200) / 10}。raw 为帧内原始字节，日志仍记录未偏移的 rawTemperature。 */
    public static double temperatureCelsius(int raw) {
        return (raw + 200) / 10.0;
    }
    /** 换算后的摄氏温度是否落在人体体温合理区间内（NaN/越界均判异常）。 */
    public static boolean plausibleTemperature(double celsius) {
        return !Double.isNaN(celsius) && celsius > TEMPERATURE_MIN_C && celsius < TEMPERATURE_MAX_C;
    }

    public static int typeOf(String metricId) {
        switch (metricId == null ? "" : metricId) {
            case KEY_HEART_RATE: return TYPE_HEART_RATE;
            case KEY_SPO2: return TYPE_SPO2;
            case KEY_PRESSURE: return TYPE_PRESSURE;
            case KEY_HRV: return TYPE_HRV;
            case KEY_TEMPERATURE: return TYPE_TEMPERATURE;
            default: return 0;
        }
    }

    public static boolean validType(int type) {
        return type == TYPE_HEART_RATE || type == TYPE_SPO2 || type == TYPE_PRESSURE
                || type == TYPE_HRV || type == TYPE_TEMPERATURE || type == TYPE_ONE_CLICK;
    }

    /**
     * 开始帧：按厂商 {@code StartHeartRateReq.getSimpleReq} 规则，type>=3 且 !=10 时
     * 第 2 字节填 BCD(25)=0x25，其余填 0；停止帧固定 [type,0,0]。
     */
    public static byte[] startCommand(int type) {
        int param = type >= 3 && type != TYPE_HRV ? 0x25 : 0;
        return RingProtocol.command(OPCODE_START, type, param, 0);
    }

    public static byte[] stopCommand(int type) {
        return RingProtocol.command(OPCODE_STOP, type, 0, 0);
    }

    /** 停止包防抖：同 type 且距上次发送不足窗口时跳过。 */
    public static boolean shouldSendStop(int lastType, long lastAtMs, int type, long nowMs) {
        return lastType != type || lastAtMs < 0 || nowMs - lastAtMs >= STOP_DEBOUNCE_MS;
    }

    /**
     * 应答解析后的已知指标值。T21：values 只包含「逐项独立判定的有效正值」——
     * 0 值、超合理区间的异常值（如体温）都不会进入 values，也不会连带同帧其它有效指标；
     * 缺失某个 key 即表示该项本次判定失败（0/异常不成功）。
     */
    public static final class Reply {
        public final int type;
        public final int status;
        public final Map<String, Double> values;
        public final int rawTemperature;
        /** T19：帧内带体温字段但换算值超出合理区间（异常，不作为成功值）。 */
        public final boolean temperatureAbnormal;
        public final String failure;

        Reply(int type, int status, Map<String, Double> values, int rawTemperature, String failure) {
            this(type, status, values, rawTemperature, false, failure);
        }

        Reply(int type, int status, Map<String, Double> values, int rawTemperature,
              boolean temperatureAbnormal, String failure) {
            this.type = type;
            this.status = status;
            this.values = Collections.unmodifiableMap(values);
            this.rawTemperature = rawTemperature;
            this.temperatureAbnormal = temperatureAbnormal;
            this.failure = failure == null ? "" : failure;
        }

        public boolean ok() { return failure.isEmpty(); }

        /** 是否至少包含一个真实有效正值（T21：逐项独立，不再要求同帧所有字段均有效）。 */
        public boolean hasRealValues() {
            if (!ok() || values.isEmpty()) return false;
            for (Double value : values.values()) {
                if (value == null || value.isNaN() || value.isInfinite() || value <= 0) return false;
            }
            return true;
        }

        /**
         * 帧是否携带可判读数据：至少一个有效正值，或带异常体温字段。
         * 全 0 确认/进度帧为 false（不是结果帧）。
         */
        public boolean hasAnyData() {
            return ok() && (!values.isEmpty() || temperatureAbnormal);
        }

        /** 同帧中逐项有效的指标 key（按解析顺序，逗号分隔；用于日志）。 */
        public String validKeys() {
            StringBuilder out = new StringBuilder();
            for (String key : values.keySet()) {
                if (out.length() > 0) out.append(',');
                out.append(key);
            }
            return out.toString();
        }
    }

    /**
     * 帧是否可判读（纯函数判定，供单测/工具使用；RingClient 收尾走静默窗口）：
     * - 错误帧 / status != 0：明确失败 → true
     * - type 不匹配：非当前请求 → false
     * - status == 0 且全 0（进度/确认帧）：false，继续等待真实值或超时
     * - status == 0 且至少一个有效正值（逐项独立）：true
     * - status == 0 且带异常体温字段：true（异常项在控制器判失败，不连带其它有效项）
     * - T19 的「体温异常即终态」不再阻断其它指标：是否完成由静默窗口决定，逐项判定。
     */
    public static boolean isTerminalFrame(int expectedType, byte[] frame) {
        if (frame == null || frame.length < 3) return false;
        if (frame[0] < 0) return true;
        if ((frame[1] & 255) != expectedType) return false;
        if ((frame[2] & 255) != 0) return true;
        return parse(expectedType, frame).hasAnyData();
    }

    public static Reply parse(int expectedType, byte[] frame) {
        if (frame == null || frame.length < 3)
            return fail(expectedType, 0, "应答帧为空");
        int type = frame[1] & 255;
        int status = frame[2] & 255;
        if (frame[0] < 0) return fail(type, status, "戒指错误帧");
        if (type != expectedType) return fail(type, status, "type 不匹配：" + type);
        if (status != 0) return fail(type, status, "status=" + status);
        int p2 = frame.length > 3 ? frame[3] & 255 : 0;
        int p3 = frame.length > 4 ? frame[4] & 255 : 0;
        int p4 = frame.length > 5 ? frame[5] & 255 : 0;
        int p7 = frame.length > 8 ? frame[8] & 255 : 0;
        Map<String, Double> values = new LinkedHashMap<>();
        int rawTemperature = 0;
        boolean temperatureAbnormal = false;
        switch (type) {
            case TYPE_HEART_RATE:
                if (p2 > 0) values.put(KEY_HEART_RATE, (double) p2);
                break;
            case TYPE_SPO2:
                if (p2 > 0) values.put(KEY_SPO2, (double) p2);
                break;
            case TYPE_PRESSURE:
                if (p2 > 0) values.put(KEY_PRESSURE, (double) p2);
                break;
            case TYPE_HRV: {
                int hrv = hrvValue(p2, p3);
                if (hrv > 0) values.put(KEY_HRV, (double) hrv);
                break;
            }
            case TYPE_TEMPERATURE:
                rawTemperature = p2;
                // T21：0 值 = 进度/确认帧（不进入 values）；非 0 但换算越界 = 异常（不进入 values，不作为成功值）。
                if (rawTemperature > 0) {
                    if (plausibleTemperature(temperatureCelsius(rawTemperature))) {
                        values.put(KEY_TEMPERATURE, temperatureCelsius(rawTemperature));
                    } else {
                        temperatureAbnormal = true;
                    }
                }
                break;
            case TYPE_ONE_CLICK:
                // 已确认字段：p[2] 心率、p[3] HRV、p[4] 压力、p[7] 体温原始值，换算 (raw + 200) / 10。
                // p[5..6]、p[8]、p[9] 等未知字段不解析、不对外暴露。
                // T21：四项逐项独立判定——任一字段为 0 或异常只剔除该项，不连带其它有效指标。
                if (p2 > 0) values.put(KEY_HEART_RATE, (double) p2);
                if (p3 > 0) values.put(KEY_HRV, (double) p3);
                if (p4 > 0) values.put(KEY_PRESSURE, (double) p4);
                rawTemperature = p7;
                if (rawTemperature > 0) {
                    if (plausibleTemperature(temperatureCelsius(rawTemperature))) {
                        values.put(KEY_TEMPERATURE, temperatureCelsius(rawTemperature));
                    } else {
                        temperatureAbnormal = true;
                    }
                }
                break;
            default:
                return fail(type, status, "未知 type：" + type);
        }
        return new Reply(type, status, values, rawTemperature, temperatureAbnormal, "");
    }

    /** type10 HRV 高低字节合并规则（与历史 HRVRsp 解码一致）；>255 归零。 */
    static int hrvValue(int low, int high) {
        if (high != 0) {
            if (low != 0) {
                int merged = (high << 8) | low;
                return merged > 255 ? 0 : merged;
            }
            return high;
        }
        return low;
    }

    private static Reply fail(int type, int status, String failure) {
        return new Reply(type, status, new LinkedHashMap<>(), 0, failure);
    }

    /** 原始帧十六进制（用于日志与体温原始帧记录）。 */
    public static String hex(byte[] frame) {
        if (frame == null) return "";
        StringBuilder out = new StringBuilder(frame.length * 2);
        for (byte b : frame) {
            out.append(String.format("%02X", b & 255));
        }
        return out.toString();
    }
}