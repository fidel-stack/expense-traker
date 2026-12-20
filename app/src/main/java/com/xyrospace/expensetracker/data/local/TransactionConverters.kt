package com.xyrospace.expensetracker.data.local

import androidx.room.TypeConverter
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionStatus
import com.xyrospace.expensetracker.data.model.TransactionType

class TransactionConverters {
    @TypeConverter
    fun transactionTypeToString(value: TransactionType): String = value.storageValue

    @TypeConverter
    fun stringToTransactionType(value: String): TransactionType =
        TransactionType.entries.firstOrNull { it.storageValue == value }
            ?: error("Unknown transaction type: $value")

    @TypeConverter
    fun transactionSourceToString(value: TransactionSource): String = value.storageValue

    @TypeConverter
    fun stringToTransactionSource(value: String): TransactionSource =
        TransactionSource.entries.firstOrNull { it.storageValue == value }
            ?: error("Unknown transaction source: $value")

    @TypeConverter
    fun transactionStatusToString(value: TransactionStatus): String = value.storageValue

    @TypeConverter
    fun stringToTransactionStatus(value: String): TransactionStatus =
        TransactionStatus.entries.firstOrNull { it.storageValue == value }
            ?: error("Unknown transaction status: $value")

    /**
     * Review enums are stored by their documented storage value. Room's implicit enum converter
     * writes the Kotlin name instead, which would never match the documented SQL (
     * `WHERE status = 'open'`), so the mapping is explicit here.
     */
    @TypeConverter
    fun reviewReasonToString(value: ReviewReason): String = value.storageValue

    @TypeConverter
    fun stringToReviewReason(value: String): ReviewReason =
        ReviewReason.entries.firstOrNull { it.storageValue == value }
            ?: error("Unknown review reason: $value")

    @TypeConverter
    fun reviewStatusToString(value: ReviewStatus): String = value.storageValue

    @TypeConverter
    fun stringToReviewStatus(value: String): ReviewStatus =
        ReviewStatus.entries.firstOrNull { it.storageValue == value }
            ?: error("Unknown review status: $value")
}
