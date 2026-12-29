package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * 自绘 5 态情绪表情脸（v0.6.1，Canvas 矢量，不用系统 emoji 字体）：
 * 径向渐变光泽球（左上高光椭圆）+ 墨色五官；96dp 大脸与 26dp 小脸共用同一套按尺寸等比缩放的绘制。
 * 5 态：happy 开心 / calm 平静 / neutral 一般 / low 低落 / irritable 烦躁，映射见 {@link #stateOf(String)}。
 */
final class EmotionFaceView extends View {
    /** 眼态 / 嘴态枚举（纯数据，供单测断言 5 态互不相同）。 */
    static final int EYE_DOTS = 0, EYE_HAPPY = 1, EYE_CALM = 2, EYE_LOW = 3, EYE_IRRIT = 4;
    static final int MOUTH_FLAT = 0, MOUTH_SMILE = 1, MOUTH_CALM = 2, MOUTH_FROWN = 3, MOUTH_WAVY = 4;

    /** 一态的纯静态描述：球体三段渐变 + 描边 + 墨色 + 眼/嘴形态参数。 */
    static final class FaceState {
        final String face;
        final int c1, c2, c3, edge, ink;
        final int eyes, mouth;

        FaceState(String face, int c1, int c2, int c3, int edge, int ink, int eyes, int mouth) {
            this.face = face;
            this.c1 = c1; this.c2 = c2; this.c3 = c3; this.edge = edge; this.ink = ink;
            this.eyes = eyes; this.mouth = mouth;
        }
    }

    /** 5 个合法情绪态，与 {@link EmotionEngine#faceOf} 输出一一对应。 */
    static String[] allFaces() {
        return new String[]{EmotionEngine.HAPPY, EmotionEngine.CALM, EmotionEngine.NEUTRAL,
                EmotionEngine.LOW, EmotionEngine.IRRITABLE};
    }

    /** 取某情绪态的静态描述；未知/空值回退到 calm 之外的中性态（neutral）。 */
    static FaceState stateOf(String face) {
        switch (face == null ? "" : face) {
            case EmotionEngine.HAPPY:
                return new FaceState(EmotionEngine.HAPPY,
                        MonetPalette.parse("#FFF2B0"), MonetPalette.parse("#FFC63F"), MonetPalette.parse("#EE8F1E"),
                        MonetPalette.parse("#C9740F"), MonetPalette.parse("#5A3A12"), EYE_HAPPY, MOUTH_SMILE);
            case EmotionEngine.CALM:
                return new FaceState(EmotionEngine.CALM,
                        MonetPalette.parse("#FFEBB6"), MonetPalette.parse("#F4BC4C"), MonetPalette.parse("#DB8F2B"),
                        MonetPalette.parse("#B8741C"), MonetPalette.parse("#5A3A12"), EYE_CALM, MOUTH_CALM);
            case EmotionEngine.LOW:
                return new FaceState(EmotionEngine.LOW,
                        MonetPalette.parse("#EAF1F8"), MonetPalette.parse("#B3C4D9"), MonetPalette.parse("#8A9DB5"),
                        MonetPalette.parse("#6C7F97"), MonetPalette.parse("#33445A"), EYE_LOW, MOUTH_FROWN);
            case EmotionEngine.IRRITABLE:
                return new FaceState(EmotionEngine.IRRITABLE,
                        MonetPalette.parse("#FFE0BE"), MonetPalette.parse("#F2965E"), MonetPalette.parse("#D0663A"),
                        MonetPalette.parse("#A84B25"), MonetPalette.parse("#4E2410"), EYE_IRRIT, MOUTH_WAVY);
            case EmotionEngine.NEUTRAL:
            default:
                return new FaceState(EmotionEngine.NEUTRAL,
                        MonetPalette.parse("#F8E7C6"), MonetPalette.parse("#E0BB80"), MonetPalette.parse("#C09053"),
                        MonetPalette.parse("#9C7341"), MonetPalette.parse("#4F3A1F"), EYE_DOTS, MOUTH_FLAT);
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String face = EmotionEngine.CALM;

    EmotionFaceView(Context c) {
        super(c);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setMood(String face) {
        this.face = face == null ? EmotionEngine.NEUTRAL : face;
        setContentDescription("情绪表情 " + EmotionEngine.labelOf(this.face));
        invalidate();
    }

    /** 兼容旧调用方：态的基础语义色（墨色）。 */
    static int colorOf(String face) {
        return stateOf(face).ink;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        if (size <= 0) return;
        FaceState st = stateOf(face);
        float s = size / 24f;
        canvas.save();
        canvas.translate((w - size) / 2f, (h - size) / 2f);
        canvas.scale(s, s);

        float cx = 12f, cy = 12f, R = 11.2f;

        // 球体：径向渐变（左上高光 → c2 → 右下 c3）。
        RadialGradient gradient = new RadialGradient(cx - R * 0.32f, cy - R * 0.40f, R * 1.25f,
                new int[]{st.c1, st.c2, st.c3}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(gradient);
        canvas.drawCircle(cx, cy, R, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.5f);
        paint.setColor(MonetPalette.alpha(st.edge, 0.6f));
        canvas.drawCircle(cx, cy, R, paint);

        // 左上光泽高光（白 40% 椭圆）。
        canvas.save();
        canvas.translate(cx - R * 0.34f, cy - R * 0.47f);
        canvas.rotate(-0.55f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x66ffffff);
        canvas.drawOval(new RectF(-R * 0.30f, -R * 0.15f, R * 0.30f, R * 0.15f), paint);
        canvas.restore();

        // 五官墨色。
        paint.setColor(st.ink);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(0.8f, R * 0.035f));

        float ex = R * 0.34f, ey = cy - R * 0.09f;
        drawEyes(canvas, st, cx, ex, ey, R);
        drawMouth(canvas, st, cx, cy, R);

        // 腮红（开心 / 烦躁）。
        if (st.eyes == EYE_HAPPY || st.eyes == EYE_IRRIT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MonetPalette.alpha(st.eyes == EYE_IRRIT ? MonetPalette.parse("#C94A22") : MonetPalette.parse("#F28A2A"), 0.26f));
            for (int sd = -1; sd <= 1; sd += 2) {
                canvas.save();
                canvas.translate(cx + sd * R * 0.54f, cy + R * 0.24f);
                canvas.drawOval(new RectF(-R * 0.16f, -R * 0.10f, R * 0.16f, R * 0.10f), paint);
                canvas.restore();
            }
        }
        canvas.restore();
    }

    private void drawEyes(Canvas canvas, FaceState st, float cx, float ex, float ey, float R) {
        switch (st.eyes) {
            case EYE_HAPPY:
                for (int sd = -1; sd <= 1; sd += 2) {
                    canvas.drawArc(new RectF(cx + sd * ex - R * 0.13f, ey + R * 0.07f - R * 0.13f,
                            cx + sd * ex + R * 0.13f, ey + R * 0.07f + R * 0.13f),
                            (float) (Math.PI * 1.12f), (float) (Math.PI * 0.76f), false, paint);
                }
                break;
            case EYE_CALM:
                for (int sd = -1; sd <= 1; sd += 2) {
                    float x = cx + sd * ex;
                    canvas.drawLine(x - R * 0.145f, ey, x + R * 0.145f, ey, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawArc(new RectF(x - R * 0.095f, ey - R * 0.095f, x + R * 0.095f, ey + R * 0.095f),
                            0, (float) Math.PI, false, paint);
                    paint.setStyle(Paint.Style.STROKE);
                }
                break;
            case EYE_LOW:
                for (int sd = -1; sd <= 1; sd += 2) {
                    float x = cx + sd * ex;
                    canvas.drawArc(new RectF(x - R * 0.12f, ey - R * 0.06f - R * 0.12f,
                            x + R * 0.12f, ey - R * 0.06f + R * 0.12f),
                            (float) (Math.PI * 0.18f), (float) (Math.PI * 0.64f), false, paint);
                }
                break;
            case EYE_IRRIT:
                for (int sd = -1; sd <= 1; sd += 2) {
                    float x = cx + sd * ex;
                    canvas.drawLine(x - sd * R * 0.15f, ey - R * 0.18f, x + sd * R * 0.12f, ey - R * 0.02f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(x + sd * R * 0.02f, ey + R * 0.08f, R * 0.06f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                }
                break;
            case EYE_DOTS:
            default:
                paint.setStyle(Paint.Style.FILL);
                for (int sd = -1; sd <= 1; sd += 2) {
                    canvas.drawCircle(cx + sd * ex, ey, R * 0.075f, paint);
                }
                paint.setStyle(Paint.Style.STROKE);
                break;
        }
    }

    private void drawMouth(Canvas canvas, FaceState st, float cx, float cy, float R) {
        float my = cy + R * 0.36f;
        paint.setStyle(Paint.Style.FILL);
        switch (st.mouth) {
            case MOUTH_SMILE: {
                RectF m = new RectF(cx - R * 0.25f, my - R * 0.12f - R * 0.25f, cx + R * 0.25f, my - R * 0.12f + R * 0.25f);
                Path mouth = new Path();
                mouth.addArc(m, (float) (Math.PI * 0.16f), (float) (Math.PI * 0.68f));
                mouth.close();
                canvas.drawPath(mouth, paint);
                // 舌头
                canvas.save();
                canvas.clipPath(mouth);
                paint.setColor(MonetPalette.parse("#EF7968"));
                canvas.drawOval(new RectF(cx - R * 0.13f, my + R * 0.02f, cx + R * 0.13f, my + R * 0.20f), paint);
                canvas.restore();
                paint.setColor(st.ink);
                break;
            }
            case MOUTH_CALM:
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawArc(new RectF(cx - R * 0.17f, my - R * 0.10f - R * 0.17f, cx + R * 0.17f, my - R * 0.10f + R * 0.17f),
                        (float) (Math.PI * 0.18f), (float) (Math.PI * 0.64f), false, paint);
                break;
            case MOUTH_FLAT: {
                paint.setStyle(Paint.Style.STROKE);
                Path flat = new Path();
                flat.moveTo(cx - R * 0.11f, my);
                flat.quadTo(cx, my + R * 0.03f, cx + R * 0.11f, my);
                canvas.drawPath(flat, paint);
                break;
            }
            case MOUTH_FROWN:
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawArc(new RectF(cx - R * 0.17f, my + R * 0.17f - R * 0.17f, cx + R * 0.17f, my + R * 0.17f + R * 0.17f),
                        (float) (Math.PI * 1.18f), (float) (Math.PI * 0.64f), false, paint);
                break;
            case MOUTH_WAVY: {
                paint.setStyle(Paint.Style.STROKE);
                float w = R * 0.24f;
                Path wave = new Path();
                wave.moveTo(cx - w, my + R * 0.02f);
                wave.quadTo(cx - w * 0.66f, my - R * 0.07f, cx - w * 0.33f, my + R * 0.02f);
                wave.quadTo(cx, my + R * 0.11f, cx + w * 0.33f, my + R * 0.02f);
                wave.quadTo(cx + w * 0.66f, my - R * 0.07f, cx + w, my + R * 0.02f);
                canvas.drawPath(wave, paint);
                break;
            }
            default:
                break;
        }
    }
}
