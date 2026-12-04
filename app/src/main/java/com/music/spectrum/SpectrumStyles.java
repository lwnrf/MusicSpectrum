package com.music.spectrum;

/** 20 种频谱视觉样式：参考经典频谱柱、镜像倒影、LED 电平、点阵、山脊与线条等主流可视化形式。 */
final class SpectrumStyles {
    enum Shape {
        ROUND,
        CAPSULE,
        RECT,
        SEGMENT,
        THIN,
        LINE,
        DOT,
        TRIANGLE,
        MIRROR,
        RIDGE,
        WAVE,
        AREA,
        SCOPE,
        CIRCLE
    }

    static final class Style {
        final String name;
        final int[] colors;
        final Shape shape;
        final boolean glow;
        final boolean peaks;
        final boolean horizontal;
        final int background;

        Style(String name, int[] colors, Shape shape, boolean glow, boolean peaks,
              boolean horizontal, int background) {
            this.name = name;
            this.colors = colors;
            this.shape = shape;
            this.glow = glow;
            this.peaks = peaks;
            this.horizontal = horizontal;
            this.background = background;
        }
    }

    static final Style[] ALL = {
            new Style("霓虹", new int[]{0xFF28F1B3, 0xFF36CFFF, 0xFF8B5CF6, 0xFFFF5CB8},
                    Shape.ROUND, true, true, false, 0xFF000000),
            new Style("极光", new int[]{0xFF0B3D91, 0xFF1B6BFF, 0xFF22D3EE, 0xFFA5F3FC},
                    Shape.ROUND, true, true, false, 0xFF000308),
            new Style("落日", new int[]{0xFFFF3D00, 0xFFFF8A00, 0xFFFFC93C, 0xFFFFF3B0},
                    Shape.CAPSULE, true, true, false, 0xFF080301),
            new Style("赛博", new int[]{0xFF00E5FF, 0xFF7C4DFF, 0xFFFF2BD6, 0xFFFF2BD6},
                    Shape.RECT, true, true, false, 0xFF030008),
            new Style("电平", new int[]{0xFF21E06B, 0xFFB6F02E, 0xFFFFC61F, 0xFFFF3B30},
                    Shape.SEGMENT, true, true, false, 0xFF040806),
            new Style("冰蓝", new int[]{0xFF0EA5E9, 0xFF67E8F9, 0xFFE0F7FF},
                    Shape.THIN, true, false, false, 0xFF000508),
            new Style("紫罗兰", new int[]{0xFF4C1D95, 0xFF8B5CF6, 0xFFD8B4FE},
                    Shape.CAPSULE, true, true, false, 0xFF050208),
            new Style("萤火", new int[]{0xFF34D399, 0xFFA3E635, 0xFFFDE68A},
                    Shape.DOT, true, false, false, 0xFF010503),
            new Style("熔岩", new int[]{0xFF7F1D1D, 0xFFEF4444, 0xFFFB923C},
                    Shape.TRIANGLE, true, true, false, 0xFF070101),
            new Style("琥珀", new int[]{0xFFB45309, 0xFFF59E0B, 0xFFFDE68A},
                    Shape.ROUND, false, true, false, 0xFF070400),
            new Style("粉红", new int[]{0xFFEC4899, 0xFFF472B6, 0xFFFBCFE8},
                    Shape.ROUND, true, true, false, 0xFF080206),
            new Style("电光", new int[]{0xFF22D3EE, 0xFFA5F3FC, 0xFFFFFFFF},
                    Shape.LINE, true, false, false, 0xFF000305),
            new Style("彩虹", new int[]{0xFFFF4D4D, 0xFFFFB020, 0xFFFFFF3D, 0xFF3DDC84, 0xFF36CFFF, 0xFF8B5CF6, 0xFFFF5CB8},
                    Shape.ROUND, true, true, true, 0xFF000000),
            new Style("倒影", new int[]{0xFF36CFFF, 0xFF8B5CF6, 0xFFFF5CB8},
                    Shape.MIRROR, true, true, false, 0xFF000205),
            new Style("点阵", new int[]{0xFF22D3EE, 0xFF60A5FA, 0xFFA78BFA},
                    Shape.DOT, false, false, false, 0xFF010204),
            new Style("山脊", new int[]{0xFF34D399, 0xFF22D3EE, 0xFF3B82F6},
                    Shape.RIDGE, true, false, false, 0xFF000302),
            new Style("细线", new int[]{0xFFE5E7EB, 0xFFFFFFFF},
                    Shape.LINE, false, false, false, 0xFF000000),
            new Style("糖果", new int[]{0xFFFF9AA2, 0xFFFFB7B2, 0xFFB5EAD7, 0xFFC7CEEA},
                    Shape.CAPSULE, false, true, false, 0xFF050408),
            new Style("星夜", new int[]{0xFF1E3A8A, 0xFF3B82F6, 0xFF93C5FD, 0xFFF0F9FF},
                    Shape.ROUND, true, true, false, 0xFF010206),
            new Style("水墨", new int[]{0xFF4B5563, 0xFF9CA3AF, 0xFFF9FAFB},
                    Shape.RECT, false, true, false, 0xFF070708),
            // 以下 8 种参考用户提供的 LED 屏 / 波形 / 点阵图片
            new Style("LED彩虹", new int[]{0xFFFF4D4D, 0xFFFFB020, 0xFFFFFF3D, 0xFF3DDC84, 0xFF36CFFF, 0xFF8B5CF6, 0xFFFF5CB8},
                    Shape.SEGMENT, true, true, true, 0xFF000000),
            new Style("LED霓虹", new int[]{0xFF00E5A0, 0xFF00BFFF, 0xFF8B5CF6, 0xFFFF2BD6, 0xFFFF3060},
                    Shape.SEGMENT, true, true, false, 0xFF000000),
            new Style("LED冰晶", new int[]{0xFF7C3AED, 0xFF3B82F6, 0xFF22D3EE, 0xFFFFFFFF},
                    Shape.SEGMENT, true, true, false, 0xFF020208),
            new Style("波形", new int[]{0xFF22D3EE, 0xFF8B5CF6, 0xFFEC4899, 0xFFF59E0B, 0xFF34D399},
                    Shape.WAVE, true, false, true, 0xFF080010),
            new Style("星点", new int[]{0xFFFF4D4D, 0xFFFFB020, 0xFFFFFF3D, 0xFF3DDC84, 0xFF36CFFF, 0xFF8B5CF6, 0xFFFF5CB8},
                    Shape.DOT, true, false, true, 0xFF000005),
            new Style("车机", new int[]{0xFFEC4899, 0xFFF8FAFC, 0xFF34D399, 0xFF3B82F6},
                    Shape.ROUND, false, true, false, 0xFF000000),
            new Style("钢琴", new int[]{0xFFFF1493, 0xFF8B5CF6, 0xFF3B82F6, 0xFF22D3EE, 0xFF34D399, 0xFFFDE047, 0xFFFB923C, 0xFFEF4444},
                    Shape.SEGMENT, true, true, false, 0xFF050005),
            new Style("炫光", new int[]{0xFF8B5CF6, 0xFFEC4899, 0xFF22D3EE},
                    Shape.WAVE, true, false, false, 0xFF050010),
            // 新增 3 种样式
            new Style("面积", new int[]{0xFF0EA5E9, 0xFF22D3EE, 0xFF67E8F9},
                    Shape.AREA, true, false, false, 0xFF000508),
            new Style("示波", new int[]{0xFF34D399, 0xFF22D3EE, 0xFF3B82F6},
                    Shape.SCOPE, true, false, false, 0xFF000302),
            new Style("圆环", new int[]{0xFFFF4D4D, 0xFFFFB020, 0xFFFFFF3D, 0xFF3DDC84, 0xFF36CFFF, 0xFF8B5CF6, 0xFFFF5CB8},
                    Shape.CIRCLE, true, true, false, 0xFF000205)
    };

    static final int COUNT = ALL.length;

    private SpectrumStyles() {
    }

    static Style get(int index) {
        return ALL[Math.max(0, Math.min(COUNT - 1, index))];
    }
}
