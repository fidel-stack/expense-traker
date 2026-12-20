package com.xyrospace.expensetracker.di

import com.xyrospace.expensetracker.notifications.CategoryNotifier
import com.xyrospace.expensetracker.notifications.CategoryPrompt
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class NotificationModule {
    @Binds
    abstract fun bindCategoryPrompt(notifier: CategoryNotifier): CategoryPrompt
}
