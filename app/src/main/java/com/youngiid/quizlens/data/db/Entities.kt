package com.youngiid.quizlens.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "question_banks")
data class QuestionBankEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "source_file_name")
    val sourceFileName: String,
    @ColumnInfo(name = "question_count")
    val questionCount: Int,
    @ColumnInfo(name = "is_active")
    val isActive: Boolean,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

@Entity(
    tableName = "questions",
    foreignKeys = [
        ForeignKey(
            entity = QuestionBankEntity::class,
            parentColumns = ["id"],
            childColumns = ["bank_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["bank_id"]),
        Index(value = ["bank_id", "stem_norm"])
    ]
)
data class QuestionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "bank_id")
    val bankId: Long,
    val type: String,
    @ColumnInfo(name = "stem_raw")
    val stemRaw: String,
    @ColumnInfo(name = "stem_norm")
    val stemNorm: String,
    @ColumnInfo(name = "stem_length")
    val stemLength: Int,
    @ColumnInfo(name = "is_generic_stem")
    val isGenericStem: Boolean,
    @ColumnInfo(name = "options_json")
    val optionsJson: String,
    @ColumnInfo(name = "answer_texts_json")
    val answerTextsJson: String,
    val explanation: String? = null
)

@Entity(
    tableName = "ngram_postings",
    primaryKeys = ["bank_id", "field_type", "gram_code"],
    foreignKeys = [
        ForeignKey(
            entity = QuestionBankEntity::class,
            parentColumns = ["id"],
            childColumns = ["bank_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["bank_id"])
    ]
)
data class NgramPostingEntity(
    @ColumnInfo(name = "bank_id")
    val bankId: Long,
    @ColumnInfo(name = "field_type")
    val fieldType: Int,
    @ColumnInfo(name = "gram_code")
    val gramCode: Int,
    @ColumnInfo(name = "doc_freq")
    val docFreq: Int,
    @ColumnInfo(name = "question_ids_blob", typeAffinity = ColumnInfo.BLOB)
    val questionIdsBlob: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NgramPostingEntity) return false
        return bankId == other.bankId &&
            fieldType == other.fieldType &&
            gramCode == other.gramCode &&
            docFreq == other.docFreq &&
            questionIdsBlob.contentEquals(other.questionIdsBlob)
    }

    override fun hashCode(): Int {
        var result = bankId.hashCode()
        result = 31 * result + fieldType
        result = 31 * result + gramCode
        result = 31 * result + docFreq
        result = 31 * result + questionIdsBlob.contentHashCode()
        return result
    }
}
