package com.wangzan101.ultronpro.cap.phone.a11y;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Two rows of list items that can only be long-pressed: they have no text, and the text is on the child node (this is the case for list rows that only bring up the menu after pressing and holding). */
public class LongClickableRowActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (String text : new String[] {"First row", "Second line"}) {
            LinearLayout row = new LinearLayout(this);
            row.setLongClickable(true);
            row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 240));
            TextView label = new TextView(this);
            label.setText(text);
            label.setTextSize(36);
            row.addView(label);
            list.addView(row);
        }
        setContentView(list);
    }
}
