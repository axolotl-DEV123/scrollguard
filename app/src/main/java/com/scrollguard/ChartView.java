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
        float dp = getResources().getDisplayMetrics().density;
        float text = 12 * getResources().getDisplayMetrics().scaledDensity;
        float width = (float) getWidth() / Math.max(1, values.length);
        float height = getHeight() - text * 1.8f;
        for (int i = 0; i < values.length; i++) {
            // Empty slots keep a stub so the time axis stays readable.
            float bar = Math.max(3 * dp, height * values[i] / max);
            paint.setColor(values[i] == 0 ? 0xFF2C313C : 0xFFFF4D5A);
            canvas.drawRoundRect(i * width + dp, getHeight() - bar, (i + 1) * width - dp, getHeight(),
                    3 * dp, 3 * dp, paint);
        }
        paint.setColor(0xFF8B93A3);
        paint.setTextSize(text);
        canvas.drawText("peak " + max + " swipes", 0, text, paint);
    }
}
