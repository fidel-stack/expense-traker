package com.xyrospace.expensetracker.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.ui.theme.LocalIsDarkTheme

fun parseCategoryColor(hex: String): Color = try {
    Color(AndroidColor.parseColor(hex))
} catch (_: IllegalArgumentException) {
    Color.Gray
}

/** Category colors are dark tones, so they are lightened where the background is dark too. */
@Composable
fun categoryTint(category: CategoryEntity): Color {
    val color = parseCategoryColor(category.color)
    return if (LocalIsDarkTheme.current) lerp(color, Color.White, 0.45f) else color
}

/** Positive/income color that keeps contrast in both light and dark themes. */
@Composable
fun incomeAmountColor(): Color =
    if (LocalIsDarkTheme.current) Color(0xFF81C784) else Color(0xFF2E7D32)

/** Icons a category can be given. Every one is known to [categoryIconFor]. */
val categoryIconChoices: List<String> = listOf(
    "star", "restaurant", "local_cafe", "directions_bus", "flight", "shopping_bag", "receipt_long",
    "phone_android", "medical_services", "fitness_center", "movie", "school", "home", "build", "work",
    "payments", "savings", "groups", "child_care", "pets", "card_giftcard", "favorite", "more_horiz",
)

/** Dark enough for a white check mark, and the same tones the built-in categories use. */
val categoryColorChoices: List<String> = listOf(
    "#1565C0", "#C62828", "#AD1457", "#6A1B9A", "#4527A0", "#283593", "#00838F", "#00695C",
    "#2E7D32", "#558B2F", "#EF6C00", "#5D4037", "#546E7A",
)

fun categoryIconFor(icon: String): ImageVector = when (icon) {
    "restaurant" -> Icons.Filled.Restaurant
    "directions_bus" -> Icons.Filled.DirectionsBus
    "shopping_bag" -> Icons.Filled.ShoppingBag
    "receipt_long" -> Icons.AutoMirrored.Filled.ReceiptLong
    "phone_android" -> Icons.Filled.PhoneAndroid
    "medical_services" -> Icons.Filled.MedicalServices
    "movie" -> Icons.Filled.Movie
    "school" -> Icons.Filled.School
    "home" -> Icons.Filled.Home
    "payments" -> Icons.Filled.Payments
    "groups" -> Icons.Filled.Groups
    "more_horiz" -> Icons.Filled.MoreHoriz
    "percent" -> Icons.Filled.Percent
    "account_balance" -> Icons.Filled.AccountBalance
    "account_balance_wallet" -> Icons.Filled.AccountBalanceWallet
    "savings" -> Icons.Filled.Savings
    "autorenew" -> Icons.Filled.Autorenew
    "swap_horiz" -> Icons.Filled.SwapHoriz
    "flight" -> Icons.Filled.Flight
    "work" -> Icons.Filled.Work
    "fitness_center" -> Icons.Filled.FitnessCenter
    "pets" -> Icons.Filled.Pets
    "card_giftcard" -> Icons.Filled.CardGiftcard
    "local_cafe" -> Icons.Filled.LocalCafe
    "child_care" -> Icons.Filled.ChildCare
    "build" -> Icons.Filled.Build
    "favorite" -> Icons.Filled.Favorite
    "star" -> Icons.Filled.Star
    else -> Icons.AutoMirrored.Filled.HelpOutline
}

@Composable
fun CategoryAvatar(
    category: CategoryEntity?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val color = category?.let { categoryTint(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = category?.let { categoryIconFor(it.icon) } ?: Icons.AutoMirrored.Filled.HelpOutline,
            contentDescription = category?.name,
            tint = color,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}
