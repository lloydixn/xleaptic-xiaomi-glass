package io.github.xleaptic;

import android.view.View;

/** A bottom-navigation tab hosted by MainActivity. */
interface MainTab {
    View view();
    void onShown();
    void onHidden();
}