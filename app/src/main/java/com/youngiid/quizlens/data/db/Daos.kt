package com.youngiid.quizlens.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface QuestionBankDao {

    @Query("SELECT * FROM question_banks ORDER BY is_active DESC, created_at DESC")
    fun observeAllBanks(): Flow<List<QuestionBankEntity>>

    @Query("SELECT * FROM question_banks ORDER BY is_active DESC, created_at DESC")
    suspend fun getAllBanks(): List<QuestionBankEntity>

    @Query("SELECT * FROM question_banks WHERE is_active = 1 LIMIT 1")
    fun observeActiveBank(): Flow<QuestionBankEntity?>

    @Query("SELECT * FROM question_banks WHERE is_active = 1 LIMIT 1")
    suspend fun getActiveBank(): QuestionBankEntity?

    @Query("SELECT * FROM question_banks WHERE id = :bankId LIMIT 1")
    suspend fun getBankById(bankId: Long): QuestionBankEntity?

    @Insert
    suspend fun insertBank(bank: QuestionBankEntity): Long

    @Query("UPDATE question_banks SET question_count = :count WHERE id = :bankId")
    suspend fun updateQuestionCount(bankId: Long, count: Int)

    @Query("UPDATE question_banks SET is_active = 0")
    suspend fun clearAllActive()

    @Query("UPDATE question_banks SET is_active = 1 WHERE id = :bankId")
    suspend fun markActive(bankId: Long)

    @Transaction
    suspend fun setActiveBank(bankId: Long) {
        clearAllActive()
        markActive(bankId)
    }

    @Query("DELETE FROM question_banks WHERE id = :bankId")
    suspend fun deleteBank(bankId: Long)
}

@Dao
interface QuestionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQuestions(questions: List<QuestionEntity>): List<Long>

    @Query("SELECT * FROM questions WHERE bank_id = :bankId ORDER BY id ASC")
    suspend fun getAllByBank(bankId: Long): List<QuestionEntity>

    @Query(
        """
        SELECT * FROM questions
        WHERE bank_id = :bankId
          AND (:keyword = '' OR stem_raw LIKE '%' || :keyword || '%' OR answer_texts_json LIKE '%' || :keyword || '%')
        ORDER BY id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchInBank(
        bankId: Long,
        keyword: String,
        limit: Int = 100,
        offset: Int = 0
    ): List<QuestionEntity>

    @Query("SELECT COUNT(*) FROM questions WHERE bank_id = :bankId")
    suspend fun countByBank(bankId: Long): Int

    @Query("DELETE FROM questions WHERE id = :questionId")
    suspend fun deleteQuestion(questionId: Long)
}

@Dao
interface NgramPostingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPostings(postings: List<NgramPostingEntity>)

    @Query("SELECT * FROM ngram_postings WHERE bank_id = :bankId")
    suspend fun getPostingsByBank(bankId: Long): List<NgramPostingEntity>

    @Query("DELETE FROM ngram_postings WHERE bank_id = :bankId")
    suspend fun deleteByBank(bankId: Long)
}
