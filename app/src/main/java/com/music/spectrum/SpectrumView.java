package com.music.spectrum;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.Arrays;

/** 只负责频谱呈现，音频数据由 AudioEngine 提供，支持 20 种样式。 */
public final class SpectrumView extends View {
    private static final int MAX_BARS = 96;

    private final Object dataLock = new Object();
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint peakPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint restPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint backgroundPaint = new Paint();
    private final Paint segmentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path barPath = new Path();
    private final Path ridgePath = new Path();
    private final float[] values = new float[MAX_BARS];
    private final float[] peaks = new float[MAX_BARS];
    private float[] spectrum = new float[AudioEngine.SPECTRUM_BINS];

    private int barCount = 56;
    private int styleIndex = 0;
    private SpectrumStyles.Style style = SpectrumStyles.ALL[0];
    private float sensitivity = 1.2f;
    private float smoothing = 0.45f;
    private boolean previewMode;
    private boolean active;
    private long lastFrameTime;
    private Bitmap segmentMask;
    private final float density;

    public SpectrumView(Context context) {
        this(context, null);
    }

    public SpectrumView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setClickable(true);
        setContentDescription("实时音频频谱");
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        lineGlowPaint.setStyle(Paint.Style.STROKE);
        lineGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        peakPaint.setStrokeWidth(dp(2));
        peakPaint.setStrokeCap(Paint.Cap.ROUND);
        rebuildPaints();
    }

    public void submitSpectrum(float[] bins) {
        if (bins == null || bins.length != AudioEngine.SPECTRUM_BINS) {
            return;
        }
        synchronized (dataLock) {
            spectrum = bins.clone();
        }
        postInvalidateOnAnimation();
    }

    public void setActive(boolean active) {
        this.active = active;
        if (!active) {
            synchronized (dataLock) {
                Arrays.fill(spectrum, 0f);
            }
        }
        lastFrameTime = 0L;
        postInvalidateOnAnimation();
    }

    public void setSensitivity(float sensitivity) {
        this.sensitivity = sensitivity;
        postInvalidateOnAnimation();
    }

    public void setSmoothing(float smoothing) {
        this.smoothing = Math.max(0f, Math.min(0.9f, smoothing));
    }

    public void setBarCount(int barCount) {
        this.barCount = Math.max(24, Math.min(MAX_BARS, barCount));
        if (values.length > this.barCount) {
            Arrays.fill(values, this.barCount, values.length, 0f);
            Arrays.fill(peaks, this.barCount, peaks.length, 0f);
        }
        postInvalidateOnAnimation();
    }

    public void setStyleIndex(int index) {
        this.styleIndex = Math.max(0, Math.min(SpectrumStyles.COUNT - 1, index));
        rebuildPaints();
        postInvalidateOnAnimation();
    }

    /** 预览模式：不绘制背景和水波倒影，简化显示。 */
    public void setPreviewMode(boolean preview) {
        this.previewMode = preview;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        rebuildPaints();
    }

    private void rebuildPaints() {
        style = SpectrumStyles.get(styleIndex);
        setBackgroundColor(style.background);
        int width = getWidth();
        int height = getHeight();
        if (height <= 0) {
            return;
        }

        Shader barShader;
        if (style.horizontal && width > 0) {
            barShader = new LinearGradient(0f, 0f, width, 0f, style.colors, null, Shader.TileMode.CLAMP);
        } else {
            barShader = new LinearGradient(0f, height, 0f, 0f, style.colors,
                    positions(style.colors.length), Shader.TileMode.CLAMP);
        }
        barPaint.setShader(barShader);
        linePaint.setShader(barShader);
        backgroundPaint.setShader(new LinearGradient(0f, height * 0.3f, 0f, height,
                Color.TRANSPARENT, withAlpha(style.colors[0], 30), Shader.TileMode.CLAMP));

        int middle = style.colors[style.colors.length / 2];
        glowPaint.setColor(withAlpha(middle, 48));
        lineGlowPaint.setColor(withAlpha(middle, 60));
        peakPaint.setColor(withAlpha(style.colors[style.colors.length - 1], 210));
        restPaint.setColor(withAlpha(style.colors[0], 44));
        dotPaint.setColor(withAlpha(middle, 255));
        if (style.horizontal && width > 0 && style.shape == SpectrumStyles.Shape.DOT) {
            dotPaint.setShader(new LinearGradient(0f, 0f, width, 0f,
                    style.colors, null, Shader.TileMode.CLAMP));
        } else {
            dotPaint.setShader(null);
        }

        if (style.shape == SpectrumStyles.Shape.SEGMENT) {
            buildSegmentMask();
        } else {
            segmentPaint.setShader(null);
            if (segmentMask != null) {
                segmentMask.recycle();
                segmentMask = null;
            }
        }
    }

    private void buildSegmentMask() {
        segmentPaint.setShader(null);
        if (segmentMask != null) {
            segmentMask.recycle();
        }
        int block = Math.max(2, Math.round(dp(12)));
        int gap = Math.max(1, Math.round(dp(4)));
        int pattern = block + gap;
        Bitmap bitmap = Bitmap.createBitmap(1, pattern, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < pattern; y++) {
            bitmap.setPixel(0, y, y < block ? Color.TRANSPARENT : style.background);
        }
        segmentMask = bitmap;
        segmentPaint.setShader(new BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        if (!previewMode) {
            canvas.drawRect(0f, 0f, width, height, backgroundPaint);
        }

        long now = System.nanoTime();
        float delta = lastFrameTime == 0L ? 1f / 60f : (now - lastFrameTime) / 1_000_000_000f;
        lastFrameTime = now;
        delta = Math.max(0.001f, Math.min(0.05f, delta));

        float totalEnergy = 0f;
        float[] currentSpectrum;
        synchronized (dataLock) {
            currentSpectrum = spectrum.clone();
        }

        boolean isPortrait = height > width;
        boolean mirror = style.shape == SpectrumStyles.Shape.MIRROR;
        float baseline, available;
        if (isPortrait) {
            // 竖屏：上半屏显示频谱，下半屏留出水波倒影空间
            if (style.shape == SpectrumStyles.Shape.WAVE) {
                baseline = height * 0.5f;
                available = height * 0.35f;
            } else {
                baseline = mirror ? height * 0.5f : height * 0.45f;
                available = height * 0.40f;
            }
        } else {
            // 横屏：保持原来的显示方式
            if (style.shape == SpectrumStyles.Shape.WAVE) {
                baseline = height * 0.5f;
                available = height * 0.35f;
            } else {
                baseline = mirror ? height * 0.66f : height - dp(12);
                available = mirror ? height * 0.54f : height - dp(34);
            }
        }
        // WAVE 形状为底部波形留出空间
        if (style.shape == SpectrumStyles.Shape.WAVE) {
            available = available * 0.72f;
        }
        float slot = width / (float) barCount;
        float barWidth;
        switch (style.shape) {
            case THIN:
                barWidth = Math.max(dp(1.5f), slot * 0.26f);
                break;
            case LINE:
            case WAVE:
                barWidth = Math.max(dp(1.6f), slot * 0.12f);
                break;
            case DOT:
                barWidth = 0f;
                break;
            case SEGMENT:
                barWidth = Math.max(dp(4), slot * 0.85f);
                break;
            default:
                barWidth = Math.max(dp(1.5f), slot * 0.62f);
                break;
        }
        float radius = style.shape == SpectrumStyles.Shape.CAPSULE
                ? barWidth * 0.5f
                : Math.min(barWidth * 0.45f, dp(5));

        for (int i = 0; i < barCount; i++) {
            // 分段平滑：低频快响应、中频正常、高频柔和拖尾
            float bandRatio = i / (float) barCount;
            float attack, release, peakDecay;
            if (bandRatio < 0.15f) {
                attack = 1f - (float) Math.exp(-delta * (34f - smoothing * 10f));
                release = 1f - (float) Math.exp(-delta * (18f - smoothing * 8f));
                peakDecay = 0.24f;
            } else if (bandRatio < 0.5f) {
                attack = 1f - (float) Math.exp(-delta * (24f - smoothing * 14f));
                release = 1f - (float) Math.exp(-delta * (10f - smoothing * 7f));
                peakDecay = 0.16f;
            } else {
                attack = 1f - (float) Math.exp(-delta * (18f - smoothing * 12f));
                release = 1f - (float) Math.exp(-delta * (6f - smoothing * 4f));
                peakDecay = 0.10f;
            }

            int start = (int) ((long) i * currentSpectrum.length / barCount);
            int end = Math.max(start + 1, (int) ((long) (i + 1) * currentSpectrum.length / barCount));
            end = Math.min(end, currentSpectrum.length);
            float sum = 0f;
            float maximum = 0f;
            for (int j = start; j < end; j++) {
                float sample = currentSpectrum[j];
                sum += sample;
                maximum = Math.max(maximum, sample);
            }
            float average = sum / Math.max(1, end - start);
            float target = (average * 0.35f + maximum * 0.65f) * sensitivity;
            target = Math.max(0f, Math.min(1f, (target - 0.018f) / 0.982f));
            target = (float) Math.pow(target, 0.86f);

            float previous = values[i];
            values[i] = previous + (target - previous) * (target > previous ? attack : release);
            if (values[i] < 0.0005f) {
                values[i] = 0f;
            }
            totalEnergy += values[i];

            if (values[i] >= peaks[i]) {
                peaks[i] = values[i];
            } else {
                peaks[i] = Math.max(values[i], peaks[i] - delta * peakDecay);
            }

            float centerX = slot * (i + 0.5f);
            float value = values[i];
            float peak = peaks[i];

            switch (style.shape) {
                case ROUND:
                case CAPSULE:
                case RECT:
                    drawBlock(canvas, centerX, barWidth, radius, baseline, available, value, peak);
                    break;
                case SEGMENT:
                    drawSegment(canvas, centerX, barWidth, radius, baseline, available, value, peak);
                    break;
                case THIN:
                case LINE:
                    drawLineBar(canvas, centerX, barWidth, baseline, available, value);
                    break;
                case WAVE:
                case SCOPE:
                    // WAVE/SCOPE 形状不绘制柱条，只显示波形曲线
                    break;
                case AREA:
                    // AREA 形状不绘制柱条，只显示填充区域
                    break;
                case CIRCLE:
                    // CIRCLE 形状在循环后统一绘制
                    break;
                case DOT:
                    drawDots(canvas, centerX, baseline, available, value);
                    break;
                case TRIANGLE:
                    drawTriangle(canvas, centerX, barWidth, baseline, available, value);
                    break;
                case MIRROR:
                    drawMirror(canvas, centerX, barWidth, radius, baseline, available, value, peak, height);
                    break;
                case RIDGE:
                    break;
                default:
                    break;
            }
        }

        if (style.shape == SpectrumStyles.Shape.RIDGE) {
            drawRidge(canvas, slot, baseline, available);
        }
        // WAVE/SCOPE 形状：在屏幕中间绘制波形曲线
        if (style.shape == SpectrumStyles.Shape.WAVE) {
            drawWaveform(canvas, slot, baseline, available);
        }
        if (style.shape == SpectrumStyles.Shape.SCOPE) {
            drawScope(canvas, slot, baseline, available);
        }
        // AREA 形状：填充的波形区域
        if (style.shape == SpectrumStyles.Shape.AREA) {
            drawArea(canvas, slot, baseline, available, height);
        }
        // CIRCLE 形状：圆环频谱
        if (style.shape == SpectrumStyles.Shape.CIRCLE) {
            drawCircle(canvas, width, height);
        }
        // MIRROR 形状：下半部绘制波形曲线，与柱条对称
        if (mirror) {
            drawMirrorWave(canvas, slot, baseline, available, height);
        }
        // 竖屏时绘制水波倒影（预览模式不绘制），CIRCLE 不绘制倒影
        if (!previewMode && isPortrait && !mirror && style.shape != SpectrumStyles.Shape.CIRCLE) {
            if (style.shape == SpectrumStyles.Shape.WAVE || style.shape == SpectrumStyles.Shape.SCOPE) {
                drawWaveReflection(canvas, slot, height, baseline);
            } else if (style.shape == SpectrumStyles.Shape.AREA) {
                drawAreaReflection(canvas, slot, height, baseline);
            } else {
                drawWaterReflection(canvas, slot, height, baseline);
            }
        }

        if (active || totalEnergy > 0.01f) {
            postInvalidateOnAnimation();
        } else {
            lastFrameTime = 0L;
        }
    }

    private void drawBlock(Canvas canvas, float centerX, float barWidth, float radius,
                           float baseline, float available, float value, float peak) {
        float left = centerX - barWidth * 0.5f;
        float minimumHeight = dp(2);
        if (value <= 0.012f) {
            rect.set(left, baseline - minimumHeight, left + barWidth, baseline);
            canvas.drawRoundRect(rect, radius, radius, restPaint);
            return;
        }
        float barHeight = Math.max(minimumHeight, value * available);
        float top = baseline - barHeight;
        if (style.glow) {
            glowPaint.setAlpha((int) (12 + value * 36));
            rect.set(left - dp(2), top - dp(2), left + barWidth + dp(2), baseline);
            canvas.drawRoundRect(rect, radius + dp(2), radius + dp(2), glowPaint);
        }
        rect.set(left, top, left + barWidth, baseline);
        canvas.drawRoundRect(rect, radius, radius, barPaint);
        drawPeak(canvas, left, barWidth, baseline, available, peak);
    }

    private void drawSegment(Canvas canvas, float centerX, float barWidth, float radius,
                             float baseline, float available, float value, float peak) {
        float left = centerX - barWidth * 0.5f;
        float minimumHeight = dp(2);
        if (value <= 0.012f) {
            rect.set(left, baseline - minimumHeight, left + barWidth, baseline);
            canvas.drawRoundRect(rect, radius, radius, restPaint);
            return;
        }
        float barHeight = Math.max(minimumHeight, value * available);
        float top = baseline - barHeight;
        if (style.glow) {
            rect.set(left - dp(2), top - dp(2), left + barWidth + dp(2), baseline);
            canvas.drawRoundRect(rect, radius + dp(2), radius + dp(2), glowPaint);
        }
        // 扁平格子：分段高度 = 柱条宽度 * 0.45，使格子呈宽扁矩形
        float segmentHeight = Math.max(dp(3), barWidth * 0.45f);
        float gap = Math.max(dp(2), barWidth * 0.12f);
        // 从底部向上逐段绘制
        float currentY = baseline;
        while (currentY > top + gap) {
            float segmentTop = Math.max(top, currentY - segmentHeight);
            rect.set(left, segmentTop, left + barWidth, currentY);
            canvas.drawRect(rect, barPaint);
            currentY = segmentTop - gap;
        }
        drawPeak(canvas, left, barWidth, baseline, available, peak);
    }

    private void drawLineBar(Canvas canvas, float centerX, float barWidth,
                             float baseline, float available, float value) {
        float top = baseline - Math.max(dp(2), value * available);
        if (value > 0.012f && style.glow) {
            lineGlowPaint.setStrokeWidth(barWidth * 2.6f);
            canvas.drawLine(centerX, baseline, centerX, top, lineGlowPaint);
        }
        linePaint.setStrokeWidth(barWidth);
        canvas.drawLine(centerX, baseline, centerX, top, linePaint);
    }

    private void drawDots(Canvas canvas, float centerX, float baseline, float available, float value) {
        float spacing = Math.max(dp(6), available / 46f);
        float dotRadius = Math.max(dp(1.6f), dp(2.2f));
        int count = (int) (value * available / spacing);
        if (count <= 0) {
            dotPaint.setAlpha(80);
            canvas.drawCircle(centerX, baseline - dp(2), dotRadius, dotPaint);
            dotPaint.setAlpha(255);
            return;
        }
        for (int k = 1; k <= count; k++) {
            canvas.drawCircle(centerX, baseline - k * spacing, dotRadius, dotPaint);
        }
    }

    private void drawTriangle(Canvas canvas, float centerX, float barWidth,
                              float baseline, float available, float value) {
        float half = Math.max(dp(1.5f), barWidth * 0.5f);
        float top = baseline - Math.max(dp(2), value * available);
        barPath.reset();
        barPath.moveTo(centerX, top);
        barPath.lineTo(centerX - half, baseline);
        barPath.lineTo(centerX + half, baseline);
        barPath.close();
        if (style.glow && value > 0.012f) {
            lineGlowPaint.setStrokeWidth(dp(5));
            canvas.drawPath(barPath, lineGlowPaint);
        }
        canvas.drawPath(barPath, barPaint);
    }

    private void drawMirror(Canvas canvas, float centerX, float barWidth, float radius,
                            float baseline, float available, float value, float peak, int height) {
        float left = centerX - barWidth * 0.5f;
        float minimumHeight = dp(2);
        if (value <= 0.012f) {
            rect.set(left, baseline - minimumHeight, left + barWidth, baseline);
            canvas.drawRoundRect(rect, radius, radius, restPaint);
            return;
        }
        float barHeight = Math.max(minimumHeight, value * available);
        float top = baseline - barHeight;
        if (style.glow) {
            glowPaint.setAlpha((int) (12 + value * 36));
            rect.set(left - dp(2), top - dp(2), left + barWidth + dp(2), baseline);
            canvas.drawRoundRect(rect, radius + dp(2), radius + dp(2), glowPaint);
        }
        rect.set(left, top, left + barWidth, baseline);
        canvas.drawRoundRect(rect, radius, radius, barPaint);
        drawPeak(canvas, left, barWidth, baseline, available, peak);
    }

    /** 示波器线条：比 WAVE 更细，只显示波形轮廓。 */
    private void drawScope(Canvas canvas, float slot, float baseline, float available) {
        float amplitude = available * 0.9f;
        barPath.reset();
        for (int i = 0; i < barCount; i++) {
            float x = slot * (i + 0.5f);
            float y = baseline - values[i] * amplitude;
            if (i == 0) {
                barPath.moveTo(x, y);
            } else {
                float prevX = slot * (i - 0.5f);
                float prevY = baseline - values[i - 1] * amplitude;
                float cx = (prevX + x) * 0.5f;
                barPath.quadTo(prevX, prevY, cx, (prevY + y) * 0.5f);
            }
        }
        if (barCount > 0) {
            barPath.lineTo(slot * (barCount - 0.5f), baseline - values[barCount - 1] * amplitude);
        }
        if (style.glow) {
            lineGlowPaint.setStrokeWidth(dp(4));
            canvas.drawPath(barPath, lineGlowPaint);
        }
        linePaint.setStrokeWidth(dp(1.5f));
        canvas.drawPath(barPath, linePaint);
    }

    /** 面积图：填充的波形区域，类似音频编辑器的频谱显示。 */
    private void drawArea(Canvas canvas, float slot, float baseline, float available, int height) {
        float amplitude = available * 0.85f;
        barPath.reset();
        barPath.moveTo(slot * 0.5f, baseline);
        for (int i = 0; i < barCount; i++) {
            float x = slot * (i + 0.5f);
            float y = baseline - values[i] * amplitude;
            if (i == 0) {
                barPath.lineTo(x, y);
            } else {
                float prevX = slot * (i - 0.5f);
                float prevY = baseline - values[i - 1] * amplitude;
                float cx = (prevX + x) * 0.5f;
                barPath.quadTo(prevX, prevY, cx, (prevY + y) * 0.5f);
            }
        }
        if (barCount > 0) {
            barPath.lineTo(slot * (barCount - 0.5f), baseline - values[barCount - 1] * amplitude);
        }
        barPath.lineTo(slot * (barCount - 0.5f), baseline);
        barPath.close();

        // 填充区域
        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);
        Shader shader = barPaint.getShader();
        if (shader != null) {
            fillPaint.setShader(shader);
        } else {
            fillPaint.setColor(barPaint.getColor());
        }
        fillPaint.setAlpha(100);
        canvas.drawPath(barPath, fillPaint);

        // 顶部轮廓线
        if (style.glow) {
            lineGlowPaint.setStrokeWidth(dp(6));
            canvas.drawPath(barPath, lineGlowPaint);
        }
        linePaint.setStrokeWidth(dp(2));
        canvas.drawPath(barPath, linePaint);
    }

    /** 圆环频谱：以屏幕中心为圆心，频谱值决定半径，放射状柱条。 */
    private void drawCircle(Canvas canvas, int width, int height) {
        float centerX = width * 0.5f;
        float centerY = height * 0.5f;
        float minRadius = Math.min(width, height) * 0.15f;
        float maxRadius = Math.min(width, height) * 0.4f;
        float radiusRange = maxRadius - minRadius;

        // 获取颜色：优先使用 style.colors，避免 barPaint Shader 导致 getColor() 返回透明
        int baseColor = style.colors.length > 0 ? style.colors[style.colors.length / 2] : 0xFF36CFFF;

        // 绘制圆环上的频谱柱
        for (int i = 0; i < barCount; i++) {
            float angle = (float) (2.0 * Math.PI * i / barCount - Math.PI * 0.5);
            float value = values[i];
            // 即使没有声音也显示最小柱条
            float effectiveValue = Math.max(0.03f, value);
            float innerRadius = minRadius;
            float outerRadius = minRadius + effectiveValue * radiusRange;

            float startX = centerX + (float) Math.cos(angle) * innerRadius;
            float startY = centerY + (float) Math.sin(angle) * innerRadius;
            float endX = centerX + (float) Math.cos(angle) * outerRadius;
            float endY = centerY + (float) Math.sin(angle) * outerRadius;

            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(4));
            paint.setStrokeCap(Paint.Cap.ROUND);
            // 使用 style.colors 中的颜色，按角度取不同颜色
            int colorIndex = (int) ((i / (float) barCount) * style.colors.length);
            paint.setColor(style.colors[Math.min(colorIndex, style.colors.length - 1)]);
            paint.setAlpha((int) (120 + effectiveValue * 135));
            canvas.drawLine(startX, startY, endX, endY, paint);
        }

        // 中心装饰圆
        Paint centerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        centerPaint.setStyle(Paint.Style.STROKE);
        centerPaint.setStrokeWidth(dp(2));
        centerPaint.setColor(baseColor);
        centerPaint.setAlpha(100);
        canvas.drawCircle(centerX, centerY, minRadius - dp(4), centerPaint);
    }
    private void drawMirrorWave(Canvas canvas, float slot, float baseline, float available, int height) {
        float waveAmplitude = available * 0.6f;
        float maxY = height - dp(10);
        barPath.reset();
        boolean first = true;
        for (int i = 0; i < barCount; i++) {
            float x = slot * (i + 0.5f);
            float y = baseline + values[i] * waveAmplitude;
            y = Math.min(y, maxY);
            if (first) {
                barPath.moveTo(x, y);
                first = false;
            } else {
                float prevX = slot * (i - 0.5f);
                float prevY = baseline + values[i - 1] * waveAmplitude;
                float cx = (prevX + x) * 0.5f;
                barPath.quadTo(prevX, prevY, cx, (prevY + y) * 0.5f);
            }
        }
        if (barCount > 0) {
            barPath.lineTo(slot * (barCount - 0.5f), baseline + values[barCount - 1] * waveAmplitude);
        }
        if (style.glow) {
            lineGlowPaint.setStrokeWidth(dp(8));
            canvas.drawPath(barPath, lineGlowPaint);
        }
        linePaint.setStrokeWidth(dp(4));
        canvas.drawPath(barPath, linePaint);
    }

    private void drawRidge(Canvas canvas, float slot, float baseline, float available) {
        ridgePath.reset();
        ridgePath.moveTo(slot * 0.5f, baseline);
        for (int i = 0; i < barCount; i++) {
            ridgePath.lineTo(slot * (i + 0.5f), baseline - values[i] * available);
        }
        ridgePath.lineTo(slot * (barCount - 0.5f), baseline);
        ridgePath.close();

        if (style.glow) {
            lineGlowPaint.setStrokeWidth(dp(8));
            canvas.drawPath(ridgePath, lineGlowPaint);
        }
        canvas.drawPath(ridgePath, barPaint);

        barPath.reset();
        barPath.moveTo(slot * 0.5f, baseline - values[0] * available);
        for (int i = 1; i < barCount; i++) {
            barPath.lineTo(slot * (i + 0.5f), baseline - values[i] * available);
        }
        linePaint.setStrokeWidth(dp(2));
        canvas.drawPath(barPath, linePaint);
    }

    /** 波形曲线：以屏幕中心为基线，上下波动，参考图2 的彩虹连续波形。 */
    private void drawWaveform(Canvas canvas, float slot, float baseline, float available) {
        float amplitude = available * 0.8f;
        barPath.reset();
        for (int i = 0; i < barCount; i++) {
            float x = slot * (i + 0.5f);
            // 波形上下波动：正值向上，负值向下
            float y = baseline - values[i] * amplitude;
            if (i == 0) {
                barPath.moveTo(x, y);
            } else {
                float prevX = slot * (i - 0.5f);
                float prevY = baseline - values[i - 1] * amplitude;
                float cx = (prevX + x) * 0.5f;
                barPath.quadTo(prevX, prevY, cx, (prevY + y) * 0.5f);
            }
        }
        if (barCount > 0) {
            barPath.lineTo(slot * (barCount - 0.5f), baseline - values[barCount - 1] * amplitude);
        }
        if (style.glow) {
            lineGlowPaint.setStrokeWidth(dp(8));
            canvas.drawPath(barPath, lineGlowPaint);
        }
        linePaint.setStrokeWidth(dp(4));
        canvas.drawPath(barPath, linePaint);
    }

    /** WAVE 形状的水波倒影：下半屏绘制波形曲线的垂直翻转版本。 */
    private void drawWaveReflection(Canvas canvas, float slot, int height, float baseline) {
        float reflectTop = baseline + dp(10);
        float reflectHeight = height - reflectTop - dp(10);
        if (reflectHeight <= 0) {
            return;
        }
        float amplitude = reflectHeight * 0.6f;
        Paint reflectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        reflectPaint.setStyle(Paint.Style.STROKE);
        reflectPaint.setStrokeCap(Paint.Cap.ROUND);
        reflectPaint.setStrokeJoin(Paint.Join.ROUND);
        Shader shader = linePaint.getShader();
        if (shader != null) {
            reflectPaint.setShader(shader);
        } else {
            reflectPaint.setColor(linePaint.getColor());
        }

        barPath.reset();
        for (int i = 0; i < barCount; i++) {
            float x = slot * (i + 0.5f);
            // 倒影：波形向下翻转
            float y = reflectTop + values[i] * amplitude;
            if (i == 0) {
                barPath.moveTo(x, y);
            } else {
                float prevX = slot * (i - 0.5f);
                float prevY = reflectTop + values[i - 1] * amplitude;
                float cx = (prevX + x) * 0.5f;
                barPath.quadTo(prevX, prevY, cx, (prevY + y) * 0.5f);
            }
        }
        if (barCount > 0) {
            barPath.lineTo(slot * (barCount - 0.5f), reflectTop + values[barCount - 1] * amplitude);
        }

        // 多层绘制模拟模糊
        for (int blur = 0; blur < 3; blur++) {
            reflectPaint.setStrokeWidth(dp(4) + blur * dp(1.5f));
            reflectPaint.setAlpha(80 - blur * 25);
            canvas.drawPath(barPath, reflectPaint);
        }

        // 水面波纹线
        Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ripplePaint.setStyle(Paint.Style.STROKE);
        ripplePaint.setStrokeWidth(dp(1));
        ripplePaint.setColor(0x30FFFFFF);
        barPath.reset();
        long time = System.nanoTime();
        for (int x = 0; x < getWidth(); x += dp(4)) {
            float y = reflectTop + (float) Math.sin(x * 0.02 + time / 800_000_000.0) * dp(2);
            if (x == 0) {
                barPath.moveTo(x, y);
            } else {
                barPath.lineTo(x, y);
            }
        }
        canvas.drawPath(barPath, ripplePaint);
    }

    /** AREA 面积图倒影：下半屏绘制填充区域的垂直翻转版本。 */
    private void drawAreaReflection(Canvas canvas, float slot, int height, float baseline) {
        float reflectTop = baseline + dp(10);
        float reflectHeight = height - reflectTop - dp(10);
        if (reflectHeight <= 0) {
            return;
        }
        float amplitude = reflectHeight * 0.6f;

        barPath.reset();
        barPath.moveTo(slot * 0.5f, reflectTop);
        for (int i = 0; i < barCount; i++) {
            float x = slot * (i + 0.5f);
            float y = reflectTop + values[i] * amplitude;
            if (i == 0) {
                barPath.lineTo(x, y);
            } else {
                float prevX = slot * (i - 0.5f);
                float prevY = reflectTop + values[i - 1] * amplitude;
                float cx = (prevX + x) * 0.5f;
                barPath.quadTo(prevX, prevY, cx, (prevY + y) * 0.5f);
            }
        }
        if (barCount > 0) {
            barPath.lineTo(slot * (barCount - 0.5f), reflectTop + values[barCount - 1] * amplitude);
        }
        barPath.lineTo(slot * (barCount - 0.5f), reflectTop);
        barPath.close();

        // 填充倒影区域
        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);
        Shader shader = barPaint.getShader();
        if (shader != null) {
            fillPaint.setShader(shader);
        } else {
            fillPaint.setColor(barPaint.getColor());
        }
        // 多层绘制模拟模糊
        for (int blur = 0; blur < 3; blur++) {
            fillPaint.setAlpha(70 - blur * 20);
            canvas.drawPath(barPath, fillPaint);
        }

        // 水面波纹线
        Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ripplePaint.setStyle(Paint.Style.STROKE);
        ripplePaint.setStrokeWidth(dp(1));
        ripplePaint.setColor(0x30FFFFFF);
        barPath.reset();
        long time = System.nanoTime();
        for (int x = 0; x < getWidth(); x += dp(4)) {
            float y = reflectTop + (float) Math.sin(x * 0.02 + time / 800_000_000.0) * dp(2);
            if (x == 0) {
                barPath.moveTo(x, y);
            } else {
                barPath.lineTo(x, y);
            }
        }
        canvas.drawPath(barPath, ripplePaint);
    }

    /** 竖屏水波倒影：下半屏绘制明亮、模糊、带水面波纹的频谱倒影。 */
    private void drawWaterReflection(Canvas canvas, float slot, int height, float baseline) {
        float reflectTop = baseline + dp(6);
        float reflectHeight = height - reflectTop - dp(8);
        if (reflectHeight <= 0) {
            return;
        }
        Paint reflectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Shader shader = barPaint.getShader();
        if (shader != null) {
            reflectPaint.setShader(shader);
        } else {
            reflectPaint.setColor(barPaint.getColor());
        }
        long time = System.nanoTime();

        for (int i = 0; i < barCount; i++) {
            float value = values[i] * 0.75f;
            if (value <= 0.01f) {
                continue;
            }
            float centerX = slot * (i + 0.5f);
            // 水面波纹：两层正弦波叠加，产生自然扭曲
            float waveOffset = (float) (Math.sin(i * 0.35 + time / 700_000_000.0) * dp(6)
                    + Math.sin(i * 0.15 + time / 1_100_000_000.0) * dp(3));
            float barWidth = slot * 0.62f;
            float barHeight = value * reflectHeight * 0.7f;

            // 多层绘制模拟模糊，亮度提高
            for (int blur = 0; blur < 3; blur++) {
                float offset = blur * dp(1.5f);
                reflectPaint.setAlpha(80 - blur * 25);
                float left = centerX - barWidth * 0.5f + waveOffset + offset;
                rect.set(left, reflectTop, left + barWidth, reflectTop + barHeight);
                canvas.drawRect(rect, reflectPaint);
            }
        }

        // 水面波纹线：在倒影顶部绘制一条轻微的波动线
        Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ripplePaint.setStyle(Paint.Style.STROKE);
        ripplePaint.setStrokeWidth(dp(1));
        ripplePaint.setColor(0x30FFFFFF);
        barPath.reset();
        for (int x = 0; x < getWidth(); x += dp(4)) {
            float y = reflectTop + (float) Math.sin(x * 0.02 + time / 800_000_000.0) * dp(2);
            if (x == 0) {
                barPath.moveTo(x, y);
            } else {
                barPath.lineTo(x, y);
            }
        }
        canvas.drawPath(barPath, ripplePaint);
    }

    private void drawPeak(Canvas canvas, float left, float barWidth, float baseline,
                          float available, float peak) {
        if (!style.peaks || peak <= 0.035f) {
            return;
        }
        float peakY = baseline - peak * available - dp(4);
        canvas.drawLine(left, peakY, left + barWidth, peakY, peakPaint);
    }

    private float[] positions(int count) {
        float[] result = new float[count];
        for (int i = 0; i < count; i++) {
            result[i] = i / (float) (count - 1);
        }
        return result;
    }

    private int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private float dp(float value) {
        return value * density;
    }
}
