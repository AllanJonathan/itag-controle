package br.allan.itag

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlin.math.cos
import kotlin.math.sin

/** Paleta: tijolo da marca, âmbar e azul petróleo para o vidro ter o que desfocar. */
object Glass {
    val Brick = Color(0xFFE0462B)
    val Amber = Color(0xFFF2A33A)
    val Teal = Color(0xFF1F8A8A)
    val Violet = Color(0xFF5B4BB7)
    val Ok = Color(0xFF3BD18A)
}

data class GlassColors(
    val ground: Color,
    val ink: Color,
    val mute: Color,
    val tint: Color,
    val rimTop: Color,
    val rimBottom: Color,
)

val LocalGlassColors = staticCompositionLocalOf {
    GlassColors(Color.Black, Color.White, Color.White, Color.White, Color.White, Color.White)
}
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

fun glassColors(dark: Boolean) = if (dark) GlassColors(
    ground = Color(0xFF0E0D12),
    ink = Color(0xFFF7F5F2),
    mute = Color(0xFFF7F5F2).copy(alpha = .68f),
    tint = Color.White.copy(alpha = .08f),
    rimTop = Color.White.copy(alpha = .45f),
    rimBottom = Color.White.copy(alpha = .06f),
) else GlassColors(
    ground = Color(0xFFF1ECE6),
    ink = Color(0xFF15120F),
    mute = Color(0xFF15120F).copy(alpha = .62f),
    tint = Color.White.copy(alpha = .42f),
    rimTop = Color.White.copy(alpha = .95f),
    rimBottom = Color.White.copy(alpha = .25f),
)

/** Fundo com manchas de cor que se movem devagar; é ele que aparece desfocado atrás do vidro. */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier) {
    val c = LocalGlassColors.current
    val t by rememberInfiniteTransition(label = "bg").animateFloat(
        0f, (2 * Math.PI).toFloat(),
        infiniteRepeatable(tween(26_000, easing = LinearEasing)), label = "t"
    )
    Canvas(modifier.background(c.ground)) {
        val w = size.width; val h = size.height
        fun blob(color: Color, cx: Float, cy: Float, r: Float) =
            drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset(cx, cy), r), r, Offset(cx, cy))
        blob(Glass.Brick.copy(alpha = .85f), w * (.25f + .18f * cos(t)), h * (.18f + .08f * sin(t * 2)), w * .75f)
        blob(Glass.Amber.copy(alpha = .75f), w * (.85f + .12f * sin(t)), h * (.42f + .10f * cos(t)), w * .65f)
        blob(Glass.Teal.copy(alpha = .70f), w * (.20f + .15f * sin(t + 1f)), h * (.70f + .08f * cos(t * 2)), w * .70f)
        blob(Glass.Violet.copy(alpha = .55f), w * (.80f + .10f * cos(t + 2f)), h * (.92f + .05f * sin(t)), w * .60f)
    }
}

/** Raiz da tela: fundo animado como fonte do desfoque + conteúdo por cima. */
@Composable
fun GlassScaffold(content: @Composable BoxScope.() -> Unit) {
    val haze = remember { HazeState() }
    CompositionLocalProvider(LocalHaze provides haze) {
        Box(Modifier.fillMaxSize()) {
            GlassBackdrop(Modifier.fillMaxSize().hazeSource(haze))
            content()
        }
    }
}

/**
 * Vidro: desfoque real do que está atrás (Android 12+; antes disso, vidro fosco),
 * leve tom, borda com brilho em cima e um reflexo suave no topo.
 */
fun Modifier.glass(
    haze: HazeState?,
    colors: GlassColors,
    shape: Shape,
    tint: Color? = null,
    blur: Dp = 28.dp,
): Modifier {
    val t = tint ?: colors.tint
    val base = this.clip(shape)
    val blurred = if (haze != null) base.hazeEffect(
        state = haze,
        style = HazeStyle(
            backgroundColor = colors.ground,
            tints = listOf(HazeTint(t)),
            blurRadius = blur,
            noiseFactor = 0.08f,
            fallbackTint = HazeTint(colors.ground.copy(alpha = .82f)),
        )
    ) else base.background(t)
    return blurred
        .drawWithContent {
            drawContent()
            // reflexo no topo
            drawRect(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = .16f), 0.45f to Color.Transparent,
                ),
            )
        }
        .border(
            1.dp,
            Brush.linearGradient(listOf(colors.rimTop, colors.rimBottom, colors.rimTop.copy(alpha = .35f))),
            shape
        )
}

@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    tint: Color? = null,
    padding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalGlassColors.current
    CompositionLocalProvider(LocalContentColor provides c.ink) {
        Column(modifier.glass(LocalHaze.current, c, shape, tint).padding(padding), content = content)
    }
}

/** Botão de vidro: incha um pouco ao toque, como no Liquid Glass. */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
) {
    val c = LocalGlassColors.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 1.07f else 1f,
        spring(dampingRatio = .45f, stiffness = 500f), label = "s"
    )
    val tint = accent?.copy(alpha = if (enabled) .78f else .3f)
        ?: c.tint.copy(alpha = c.tint.alpha * if (enabled) 1.6f else .8f)
    val ink = if (accent != null) Color.White else c.ink
    Box(
        modifier
            .scale(scale)
            .heightIn(min = 46.dp)
            .glass(LocalHaze.current, c, CircleShape, tint, blur = 18.dp)
            .clickable(src, null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = ink.copy(alpha = if (enabled) 1f else .45f),
            fontWeight = FontWeight.SemiBold, fontSize = 15.sp
        )
    }
}

/** Interruptor de vidro: trilho translúcido e um botão que estica durante a troca. */
@Composable
fun GlassSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalGlassColors.current
    val x by animateDpAsState(if (checked) 22.dp else 2.dp, spring(.55f, 400f), label = "x")
    val track by animateColorAsState(
        if (checked) Glass.Brick.copy(alpha = .85f) else c.tint.copy(alpha = c.tint.alpha * 1.5f), label = "c"
    )
    Box(
        Modifier
            .size(52.dp, 32.dp)
            .glass(LocalHaze.current, c, CircleShape, track, blur = 12.dp)
            .clickable { onChange(!checked) }
    ) {
        Box(
            Modifier
                .offset(x = x, y = 2.dp)
                .size(28.dp)
                .background(Color.White, CircleShape)
                .border(1.dp, Color.Black.copy(alpha = .06f), CircleShape)
        )
    }
}

@Composable
fun GlassToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalGlassColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onChange(!value) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), fontSize = 15.sp, color = c.ink)
        GlassSwitch(value, onChange)
    }
}

/** Pílula de status com ponto colorido. */
@Composable
fun GlassPill(text: String, dot: Color) {
    val c = LocalGlassColors.current
    Row(
        Modifier.glass(LocalHaze.current, c, CircleShape, blur = 12.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(8.dp)) { drawCircle(dot) }
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
    }
}

/** Indicador de sinal em barras (0 a 4). */
@Composable
fun SignalBars(rssi: Int?) {
    val c = LocalGlassColors.current
    val level = when {
        rssi == null -> 0
        rssi > -60 -> 4
        rssi > -72 -> 3
        rssi > -84 -> 2
        else -> 1
    }
    Canvas(Modifier.size(22.dp, 16.dp)) {
        val bw = size.width / 5.5f
        for (i in 0 until 4) {
            val bh = size.height * (i + 1) / 4f
            drawRoundRect(
                color = if (i < level) c.ink else c.ink.copy(alpha = .2f),
                topLeft = Offset(i * bw * 1.45f, size.height - bh),
                size = androidx.compose.ui.geometry.Size(bw, bh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(bw / 2)
            )
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    val c = LocalGlassColors.current
    Text(text, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.ink)
}

