package app.pomnyu.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.NotificationsPaused
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pomnyu.data.AppState
import app.pomnyu.data.Repeat
import app.pomnyu.data.Status
import app.pomnyu.data.Task
import app.pomnyu.data.TriggerType
import app.pomnyu.logic.Fmt

fun triggerIcon(t: Task): ImageVector = when (t.trigger.type) {
    TriggerType.TIME -> Icons.Outlined.Alarm
    TriggerType.ARRIVE -> if (t.trigger.place == "kind:HOME") Icons.Outlined.Home else Icons.Outlined.Place
    TriggerType.LEAVE -> Icons.AutoMirrored.Outlined.Logout
    TriggerType.ROUTINE -> Icons.AutoMirrored.Outlined.DirectionsWalk
    TriggerType.ROUTE -> Icons.Outlined.DirectionsRun
    TriggerType.NONE -> if (t.day != null) Icons.Outlined.EventNote else Icons.Outlined.StickyNote2
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun AppCard(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainerLowest, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val m = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    if (onClick != null) Surface(onClick = onClick, modifier = m, shape = RoundedCornerShape(20.dp), color = color, tonalElevation = 0.dp, shadowElevation = 0.dp) { content() }
    else Surface(modifier = m, shape = RoundedCornerShape(20.dp), color = color) { content() }
}

/** Строка задачи: круг «готово», заголовок, как сработает, мини-список. */
@Composable
fun TaskRow(t: Task, st: AppState, onOpen: () -> Unit, onToggle: () -> Unit) {
    val done = t.status == Status.DONE
    val fired = t.status == Status.NOTIFIED
    val accent by animateColorAsState(
        when { done -> MaterialTheme.colorScheme.outline; fired -> MaterialTheme.colorScheme.tertiary; t.important -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.primary },
        label = "accent"
    )
    AppCard(onClick = onOpen) {
        Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
            IconButton(onClick = onToggle, modifier = Modifier.semantics { contentDescription = if (done) "Вернуть в работу" else "Отметить выполненной" }) {
                Icon(if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, tint = accent)
            }
            Column(Modifier.weight(1f).padding(top = 10.dp)) {
                Text(
                    t.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                    color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                )
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(triggerIcon(t), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (fired) "Напомнил ${t.notifiedAt?.let { Fmt.ago(it) } ?: ""}" else Fmt.trigger(t, st),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    if (t.repeat != Repeat.NONE) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Outlined.Repeat, "повтор", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (t.snoozeUntil != null && t.status == Status.ACTIVE) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Outlined.NotificationsPaused, "отложено", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (t.items.isNotEmpty()) {
                    val left = t.items.count { !it.done }
                    Text(
                        t.items.take(6).joinToString(" · ") { it.text } + if (t.items.size > 6) " …" else "",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)
                    )
                    if (left < t.items.size) Text("осталось $left из ${t.items.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
fun Pill(text: String, color: Color = MaterialTheme.colorScheme.secondaryContainer, onColor: Color = MaterialTheme.colorScheme.onSecondaryContainer, icon: ImageVector? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color).let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .heightIn(min = 32.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = onColor); Spacer(Modifier.width(6.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = onColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Dot(color: Color, size: Int = 8) = Box(Modifier.size(size.dp).clip(CircleShape).background(color))

@Composable
fun EmptyHint(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun KeyValue(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(v, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

val ListPad = PaddingValues(bottom = 120.dp)
val gap = Arrangement.spacedBy(8.dp)
