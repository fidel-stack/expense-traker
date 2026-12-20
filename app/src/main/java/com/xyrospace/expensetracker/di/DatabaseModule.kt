package com.xyrospace.expensetracker.di

import android.content.Context
import androidx.room.Room
import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.CategorySeedCallback
import com.xyrospace.expensetracker.data.local.CategoryUsageDao
import com.xyrospace.expensetracker.data.local.ExpenseTrackerDatabase
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordDao
import com.xyrospace.expensetracker.data.local.PendingReferenceDao
import com.xyrospace.expensetracker.data.local.PendingReversalDao
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.ReportDao
import com.xyrospace.expensetracker.data.local.RoomTransactionRunner
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.local.TransactionReferenceDao
import com.xyrospace.expensetracker.data.local.TransactionRunner
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ExpenseTrackerDatabase =
        Room.databaseBuilder(
            context,
            ExpenseTrackerDatabase::class.java,
            "expense-tracker.db",
        )
            .addMigrations(
                ExpenseTrackerDatabase.MIGRATION_1_2,
                ExpenseTrackerDatabase.MIGRATION_2_3,
                ExpenseTrackerDatabase.MIGRATION_3_4,
                ExpenseTrackerDatabase.MIGRATION_4_5,
                ExpenseTrackerDatabase.MIGRATION_5_6,
            )
            .addCallback(CategorySeedCallback())
            .build()

    @Provides
    fun provideTransactionDao(database: ExpenseTrackerDatabase): TransactionDao = database.transactionDao()

    @Provides
    fun provideCategoryDao(database: ExpenseTrackerDatabase): CategoryDao = database.categoryDao()

    @Provides
    fun provideCategoryUsageDao(database: ExpenseTrackerDatabase): CategoryUsageDao =
        database.categoryUsageDao()

    @Provides
    fun provideReportDao(database: ExpenseTrackerDatabase): ReportDao = database.reportDao()

    @Provides
    fun provideRecipientRuleDao(database: ExpenseTrackerDatabase): RecipientRuleDao =
        database.recipientRuleDao()

    @Provides
    fun providePendingReversalDao(database: ExpenseTrackerDatabase): PendingReversalDao =
        database.pendingReversalDao()

    @Provides
    fun provideMpesaReviewRecordDao(database: ExpenseTrackerDatabase): MpesaReviewRecordDao =
        database.mpesaReviewRecordDao()

    @Provides
    fun provideTransactionReferenceDao(database: ExpenseTrackerDatabase): TransactionReferenceDao =
        database.transactionReferenceDao()

    @Provides
    fun providePendingReferenceDao(database: ExpenseTrackerDatabase): PendingReferenceDao =
        database.pendingReferenceDao()

    @Provides
    @Singleton
    fun provideTransactionRunner(database: ExpenseTrackerDatabase): TransactionRunner =
        RoomTransactionRunner(database)
}
