package herz.cronos.utility.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.ThemeMode
import herz.cronos.utility.ui.theme.CronosBlue
import herz.cronos.utility.ui.theme.SolidSurface
import herz.cronos.utility.ui.theme.SolidSurfaceRim
import herz.cronos.utility.ui.theme.IsLightTheme

@Composable
fun SolidDialogCard(
    modifier: Modifier = Modifier,
    glow: Color = CronosBlue,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    val bg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color.White
        AppPrefs.amoled -> Color(0xFF111319)
        else -> Color(0xFF151B28)
    }
    val rim = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        SolidSurfaceRim
    } else {
        glow.copy(alpha = 0.28f)
    }
    Column(
        modifier = modifier
            .widthIn(max = 380.dp)
            .clip(shape)
            .background(bg)
            .border(0.8.dp, rim, shape)
            .padding(20.dp),
        content = content,
    )
}
