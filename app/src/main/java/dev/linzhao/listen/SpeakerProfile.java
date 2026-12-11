package dev.linzhao.listen;

/** Only a normalized embedding is persisted, never the enrollment waveform. */
final class SpeakerProfile {
    static final String MODEL = "campplus-zh-16k-v1";
    static float[] normalize(float[] input) {
        double norm = 0;
        for (float value : input) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Invalid embedding");
            norm += value * (double) value;
        }
        if (norm < 1e-12) throw new IllegalArgumentException("Empty embedding");
        float[] output = new float[input.length];
        norm = Math.sqrt(norm);
        for (int i = 0; i < input.length; i++) output[i] = (float) (input[i] / norm);
        return output;
    }

    static float cosine(float[] a, float[] b) {
        if (a.length != b.length || a.length == 0) return -1;
        double dot = 0, aa = 0, bb = 0;
        for (int i = 0; i < a.length; i++) {
            if (!Float.isFinite(a[i]) || !Float.isFinite(b[i])) return -1;
            dot += a[i] * (double) b[i];
            aa += a[i] * (double) a[i]; bb += b[i] * (double) b[i];
        }
        return aa < 1e-12 || bb < 1e-12 ? -1 : (float) Math.max(-1, Math.min(1, dot / Math.sqrt(aa * bb)));
    }

    static String encode(float[] embedding) {
        float[] values = normalize(embedding);
        StringBuilder text = new StringBuilder(MODEL);
        for (float value : values) text.append(',').append(value);
        return text.toString();
    }

    static float[] decode(String text) {
        if (text == null || text.length() > 32_000) return null;
        String[] parts = text.split(",", -1);
        if (parts.length < 65 || parts.length > 1025 || !MODEL.equals(parts[0])) return null;
        try {
            float[] values = new float[parts.length - 1];
            for (int i = 1; i < parts.length; i++) values[i - 1] = Float.parseFloat(parts[i]);
            return normalize(values);
        } catch (IllegalArgumentException invalid) { return null; }
    }
}
