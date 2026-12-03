package com.nx.android.domain.library

import com.nx.android.domain.GameConfig
import com.nx.android.domain.GameEntry

interface GameConfigRepository {
    fun migrateLegacyConfigs(games: List<GameEntry>)
    fun migrateSourceConfig(sourcePath: String, titleId: String)
    fun forTitle(titleId: String): GameConfig
    fun forSource(sourcePath: String, titleId: String?): GameConfig
    /** Whether the player has saved options for this game (as opposed to the old app's globals). */
    fun hasSource(sourcePath: String, titleId: String?): Boolean
    fun set(titleId: String?, sourcePath: String?, config: GameConfig)
}
