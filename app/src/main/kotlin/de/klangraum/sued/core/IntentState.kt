package de.klangraum.sued.core

/**
 * The user's conscious target (Absicht).
 *
 *  - [Off]: `0N` / `0S` — logically off; Neutral is preselected after OFF.
 *  - [Active]: `nN` / `nS` — active level n (1–10) with the app-controlled EQ
 *    profile.
 *  - [OffOpenRestore]: `0N!` — off with an open (failed) restore, awaiting a
 *    manual retry.
 */
sealed class IntentState {
    object Off : IntentState()
    data class Active(val level: Int, val profile: EqProfile) : IntentState()
    object OffOpenRestore : IntentState()
}
