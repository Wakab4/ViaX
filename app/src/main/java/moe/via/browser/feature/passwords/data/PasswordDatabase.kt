package moe.via.browser.feature.passwords.data

import moe.via.browser.R
import moe.via.browser.core.localization.AppStrings

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteOpenHelper
import android.database.DatabaseErrorHandler

/** Independent of BrowserDatabase and its schema versions. Only the password column is encrypted. */
internal class PasswordDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, "passwords.db", null, 1,
    DatabaseErrorHandler { throw SQLiteDatabaseCorruptException(AppStrings.getString(R.string.ui_password_db_corrupt)) }) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pass (id TEXT PRIMARY KEY NOT NULL,name TEXT,url TEXT,username TEXT,password TEXT,note TEXT,updated_at INTEGER DEFAULT 0,created_at INTEGER DEFAULT 0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported password database upgrade: $oldVersion to $newVersion")
    }
}
