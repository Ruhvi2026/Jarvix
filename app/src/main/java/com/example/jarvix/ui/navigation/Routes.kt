package com.example.jarvix.ui.navigation

// Navigation 3 Routes
sealed interface Route
data object AuthRoute : Route
data object OnboardingRoute : Route
data object DashboardRoute : Route
data class ChatRoute(val chatId: String = "general") : Route
data object SettingsRoute : Route
