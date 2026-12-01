package com.tools123.epubreader.ui.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch

/**
 * The app's own press language. Material's ripple spreads a grey wave out from the finger, which reads
 * as "system app"; the Tools123 press is a soft wash of the theme's ink over the clipped shape plus a
 * three-percent squeeze of the whole control. Both fire on the touch down, so a tap feels immediate
 * without the ripple's travel time.
 *
 * The wash is installed on `LocalIndication` in the theme, so every `clickable` in the app gets it
 * without any call site opting in. The squeeze is opt-in per control because list rows and bars should
 * not shrink under the finger - only buttons, chips, plates and icon targets do.
 *
 * [ink] is the colour the wash is tinted with. It lives on the factory (not the node) so a light/dark
 * switch rebuilds the node instead of leaving a stale colour behind.
 */
class Tools123WashIndication(private val ink: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        WashNode(interactionSource, ink)

    override fun hashCode(): Int = ink.hashCode() * 31

    override fun equals(other: Any?): Boolean = other is Tools123WashIndication && other.ink == ink

    private class WashNode(
        private val interactionSource: InteractionSource,
        private val ink: Color,
    ) : Modifier.Node(), DrawModifierNode {
        private val level = Animatable(0f)
        private var currentTarget = 0f
        private var pressCount = 0
        private var hoverCount = 0
        private var focusCount = 0

        override fun onAttach() {
            coroutineScope.launch {
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> pressCount++
                        is PressInteraction.Release -> pressCount--
                        is PressInteraction.Cancel -> pressCount--
                        is HoverInteraction.Enter -> hoverCount++
                        is HoverInteraction.Exit -> hoverCount--
                        is FocusInteraction.Focus -> focusCount++
                        is FocusInteraction.Unfocus -> focusCount--
                    }
                    val target = when {
                        pressCount > 0 -> 1f
                        hoverCount > 0 || focusCount > 0 -> 0.55f
                        else -> 0f
                    }
                    if (target != currentTarget) {
                        currentTarget = target
                        if (target == 0f) {
                            coroutineScope.launch { level.animateTo(0f, tween(210, easing = FastOutSlowInEasing)) }
                        } else if (target == 1f) {
                            coroutineScope.launch {
                                level.snapTo(0f)
                                level.animateTo(1f, tween(90, easing = LinearEasing))
                            }
                        } else {
                            coroutineScope.launch { level.animateTo(target, tween(120)) }
                        }
                        invalidateDraw()
                    }
                }
            }
        }

        override fun onDetach() {
            pressCount = 0
            hoverCount = 0
            focusCount = 0
            coroutineScope.launch { level.snapTo(0f) }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (level.value > 0.002f) {
                drawRect(ink.copy(alpha = 0.10f * level.value))
            }
        }
    }
}

@Composable
fun rememberTools123Indication(ink: Color): Indication = remember(ink) { Tools123WashIndication(ink) }

/** Shared specs so every control in the app moves at the same speed. */
object Tools123Motion {
    /** Squeeze in and back. Stiff enough that a fast tap still shows a flinch. */
    val pressSpring = spring<Float>(dampingRatio = 0.55f, stiffness = 620f)
    /** The same curve for a size, so a thumb swelling under the finger moves at the press's speed. */
    val pressSpringDp = spring<Dp>(dampingRatio = 0.55f, stiffness = 620f)
    /** Selected-colour swaps: chips, switches, tabs. Fast enough to feel welded to the tap. */
    val colorTween = tween<Color>(170)
}

/** True while the finger is down on the control, for controls that swell or slide under the finger. */
@Composable
fun pressedWhileHeld(interactionSource: MutableInteractionSource): Boolean =
    interactionSource.collectIsPressedAsState().value

/**
 * `clickable` wired to the control's own interaction source. Foundation's overload that takes a source
 * also demands an explicit indication, so every kit control passes [LocalIndication] here - that is what
 * keeps the wash alive on controls that need to read press state for their own squeeze or swell.
 */
@Composable
fun Modifier.tools123Clickable(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = this.clickable(
    interactionSource = interactionSource,
    indication = LocalIndication.current,
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = role,
    onClick = onClick,
)

/** [tools123Clickable] for on/off controls (switch, checkbox). */
@Composable
fun Modifier.tools123Toggleable(
    interactionSource: MutableInteractionSource,
    value: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onValueChange: (Boolean) -> Unit,
): Modifier = this.toggleable(
    interactionSource = interactionSource,
    indication = LocalIndication.current,
    value = value,
    enabled = enabled,
    role = role,
    onValueChange = onValueChange,
)

/** [tools123Clickable] for one-of-n controls (radio, segmented cell, tab). */
@Composable
fun Modifier.tools123Selectable(
    interactionSource: MutableInteractionSource,
    selected: Boolean,
    enabled: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = this.selectable(
    interactionSource = interactionSource,
    indication = LocalIndication.current,
    selected = selected,
    enabled = enabled,
    role = role,
    onClick = onClick,
)

/**
 * The squeeze half of the press language. Pass the control's own [interactionSource] (the one given to
 * `clickable`) so the wash and the squeeze start on the same finger event. The layer scales around the
 * centre, so pair it with a `clip` before it when the control has a fill that must stay inside a shape.
 */
@Composable
fun Modifier.tools123Press(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.97f,
): Modifier {
    val pressed = if (interactionSource is MutableInteractionSource) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, Tools123Motion.pressSpring, label = "pressScale")
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
