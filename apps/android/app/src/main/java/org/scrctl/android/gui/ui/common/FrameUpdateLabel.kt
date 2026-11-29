package org.scrctl.android.gui.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.scrctl.android.gui.R
import org.scrctl.android.gui.data.FrameUpdateMode
import org.scrctl.android.gui.data.FrameUpdatePolicy

@Composable
fun FrameUpdateMode.label(): String = stringResource(
    when (this) {
        FrameUpdateMode.Live -> R.string.frame_update_live
        FrameUpdateMode.OnDemand -> R.string.frame_update_on_demand
    },
)

@Composable
fun FrameUpdatePolicy.label(): String = if (this == FrameUpdatePolicy.Auto) {
    stringResource(R.string.frame_update_auto)
} else {
    initialMode.label()
}
