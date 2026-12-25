package com.youngiid.quizlens

import android.app.Application
import com.youngiid.quizlens.data.db.AppDatabase
import com.youngiid.quizlens.data.preferences.AppPreferences
import com.youngiid.quizlens.data.repository.QuestionBankRepository

class QuizLensApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val repository: QuestionBankRepository by lazy { QuestionBankRepository(database) }
    val preferences: AppPreferences by lazy { AppPreferences(this) }
}
