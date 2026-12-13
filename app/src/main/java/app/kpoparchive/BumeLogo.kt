package app.kpoparchive

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource

/** Original artwork with a geometric exterior alpha mask; the interior is fully opaque. */
@Composable
internal fun BumeLogo(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.bume_logo), contentDescription = "BuMe logo", modifier = modifier)
}
