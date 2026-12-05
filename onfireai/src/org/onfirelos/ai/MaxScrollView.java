/*
 * Copyright (C) 2026 ON-FireLOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.onfirelos.ai;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** A scroll view as tall as its content, up to a share of the screen. */
public class MaxScrollView extends ScrollView {

    private int mMaxHeight;

    public MaxScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setMaxHeight(int px) {
        mMaxHeight = px;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (mMaxHeight > 0) {
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(mMaxHeight, MeasureSpec.AT_MOST);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /**
     * The sheet lets its children draw past their bounds (the mic's level ring needs that),
     * so the scrolled messages are clipped here, or they show above the header and the glow.
     */
    @Override
    protected void dispatchDraw(Canvas canvas) {
        canvas.save();
        canvas.clipRect(getScrollX(), getScrollY(), getScrollX() + getWidth(),
                getScrollY() + getHeight());
        super.dispatchDraw(canvas);
        canvas.restore();
    }
}
