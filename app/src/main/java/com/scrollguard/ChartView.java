package com.scrollguard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Minimal bar chart; the scale label is the tallest bar. */
public class ChartView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int[] values = new int[0];

    public ChartView(Context context) {
        super(context);
    }

    void set(int[] v) {
        values = v;
        int sum = 0;
        for (int i : v) sum += i;
        setContentDescription("Bar chart of swipes, " + sum + " in total");
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int max = 1;
        for (int v : values) max = Math.max(max, v);
        float text = 12 * getResources().getDisplayMetrics().scaledDensity;
        float width = (float) getWidth() / Math.max(1, values.length);
        float height = getHeight() - text * 1.5f;
        paint.setColor(0xFFE53935);
        for (int i = 0; i < values.length; i++) {
            float bar = height * values[i] / max;
            canvas.drawRect(i * width + 1, getHeight() - bar, (i + 1) * width - 1, getHeight(), paint);
        }
        paint.setColor(0xFF9E9E9E);
        paint.setTextSize(text);
        canvas.drawText("max " + max + " swipes per bar", 0, text, paint);
    }
}
