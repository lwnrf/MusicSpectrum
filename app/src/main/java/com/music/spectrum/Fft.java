package com.music.spectrum;

/** 原地基 2 快速傅里叶变换，输入长度必须为 2 的幂。 */
final class Fft {
    private Fft() {
    }

    static void transform(float[] real, float[] imaginary) {
        int length = real.length;
        if (length != imaginary.length || length < 2 || (length & (length - 1)) != 0) {
            throw new IllegalArgumentException("FFT 输入长度必须为 2 的幂");
        }

        for (int i = 1, j = 0; i < length; i++) {
            int bit = length >> 1;
            while ((j & bit) != 0) {
                j ^= bit;
                bit >>= 1;
            }
            j ^= bit;
            if (i < j) {
                float tempReal = real[i];
                real[i] = real[j];
                real[j] = tempReal;
                float tempImaginary = imaginary[i];
                imaginary[i] = imaginary[j];
                imaginary[j] = tempImaginary;
            }
        }

        for (int blockSize = 2; blockSize <= length; blockSize <<= 1) {
            double angle = -2.0 * Math.PI / blockSize;
            float stepReal = (float) Math.cos(angle);
            float stepImaginary = (float) Math.sin(angle);
            int half = blockSize >> 1;
            for (int start = 0; start < length; start += blockSize) {
                float rotationReal = 1f;
                float rotationImaginary = 0f;
                for (int offset = 0; offset < half; offset++) {
                    int even = start + offset;
                    int odd = even + half;
                    float oddReal = real[odd] * rotationReal - imaginary[odd] * rotationImaginary;
                    float oddImaginary = real[odd] * rotationImaginary + imaginary[odd] * rotationReal;
                    real[odd] = real[even] - oddReal;
                    imaginary[odd] = imaginary[even] - oddImaginary;
                    real[even] += oddReal;
                    imaginary[even] += oddImaginary;

                    float nextReal = rotationReal * stepReal - rotationImaginary * stepImaginary;
                    rotationImaginary = rotationReal * stepImaginary + rotationImaginary * stepReal;
                    rotationReal = nextReal;
                }
            }
        }
    }
}
