package app.passbook.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Where the owner's own additions on top of the ledger are kept: tags, titles and notes, goals, budget and tag limits, values and
 * balances they typed in. While sample data is open these go to a file of their own, so nothing made while looking around reaches
 * the real ledger's, and nothing of the real ledger's shows on sample rows (sample and real entries share ids).
 * Routines and the owner's categories pick their files the same way ([RoutineBook.prefsName], [Categories.prefsName]).
 */
object OwnerPrefs {
    const val SAMPLE_SUFFIX = "-sample"
    fun name(context: Context, base: String): String = if ((context.applicationContext as? app.passbook.PassbookApp)?.demo == true) base + SAMPLE_SUFFIX else base
    fun of(context: Context, base: String): SharedPreferences = context.getSharedPreferences(name(context, base), Context.MODE_PRIVATE)
}
