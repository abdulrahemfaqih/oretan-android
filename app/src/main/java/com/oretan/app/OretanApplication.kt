package com.oretan.app

import android.app.Application
import com.oretan.app.data.AppDatabase
import com.oretan.app.data.NoteRepository

class OretanApplication : Application() {
    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val repository: NoteRepository by lazy { NoteRepository(this, database.noteDao()) }
}
