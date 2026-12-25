package com.example.jarvix.data.repository

import androidx.room.withTransaction
import com.example.jarvix.data.dao.EpisodicMemoryDao
import com.example.jarvix.data.dao.PreferredContactDao
import com.example.jarvix.data.dao.PriceHistoryDao
import com.example.jarvix.data.dao.ProceduralMemoryDao
import com.example.jarvix.data.dao.SemanticMemoryDao
import com.example.jarvix.data.dao.WorkingMemoryDao
import com.example.jarvix.data.database.MemoryDatabase
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import com.example.jarvix.data.entity.EpisodicMemoryEntity
import com.example.jarvix.data.entity.PreferredContactEntity
import com.example.jarvix.data.entity.PriceSnapshotEntity
import com.example.jarvix.data.entity.PriceWatchEntity
import com.example.jarvix.data.entity.ProceduralMemoryEntity
import com.example.jarvix.data.entity.SemanticMemoryEntity
import com.example.jarvix.data.entity.WorkingMemoryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class MemoryRepository(
    private val workingMemoryDao: WorkingMemoryDao,
    private val episodicMemoryDao: EpisodicMemoryDao,
    private val semanticMemoryDao: SemanticMemoryDao,
    private val proceduralMemoryDao: ProceduralMemoryDao,
    val systemMemoryDataStore: SystemMemoryDataStore,
    private val database: MemoryDatabase? = null,
    private val preferredContactDao: PreferredContactDao? = null,
    private val priceHistoryDao: PriceHistoryDao? = null
) {
    companion object {
        private val CREDIT_CARD_REGEX = Regex("""\b(?:\d[ -]?){13,19}\b""")
        private val SSN_REGEX = Regex("""\b\d{3}-\d{2}-\d{4}\b""")
        private val PASSWORD_REGEX = Regex(
            """(?i)\b(password|pwd|secret|passcode|token|api_key|apikey)\s*[:=]\s*(?!\[REDACTED_)("[^"]*"|'[^']*'|\S+)"""
        )
        private val JSON_SECRET_REGEX = Regex(
            """(?i)"(password|pwd|secret|passcode|token|api_key|apikey|authorization)"\s*:\s*"([^"]*)""""
        )
        private val BEARER_TOKEN_REGEX = Regex("""(?i)\b(Bearer\s+)([A-Za-z0-9._\-+/=]{8,})""")
        private val PREFIXED_KEY_REGEX = Regex("""\b(sk-[A-Za-z0-9_\-]{6,}|AIza[0-9A-Za-z_\-]{20,}|ghp_[A-Za-z0-9]{20,})\b""")

        fun redactSensitiveData(text: String): String {
            if (text.isEmpty()) return text
            var sanitized = text
            sanitized = BEARER_TOKEN_REGEX.replace(sanitized) { "${it.groupValues[1]}[REDACTED_TOKEN]" }
            sanitized = PREFIXED_KEY_REGEX.replace(sanitized, "[REDACTED_API_KEY]")
            sanitized = JSON_SECRET_REGEX.replace(sanitized) { """"${it.groupValues[1]}": "[REDACTED_PASSWORD]"""" }
            sanitized = CREDIT_CARD_REGEX.replace(sanitized) { match ->
                val digitsOnly = match.value.filter { it.isDigit() }
                if (digitsOnly.length in 13..19 && isLikelyCardNumber(digitsOnly)) {
                    "[REDACTED_CREDIT_CARD]"
                } else {
                    match.value
                }
            }
            sanitized = SSN_REGEX.replace(sanitized, "[REDACTED_SSN]")
            sanitized = PASSWORD_REGEX.replace(sanitized) { match ->
                "${match.groupValues[1]}: [REDACTED_PASSWORD]"
            }
            return sanitized
        }

        private fun isLikelyCardNumber(digits: String): Boolean {
            // Standard Luhn check reduces false positives on timestamps/IDs
            var sum = 0
            var doubleDigit = false
            for (i in digits.length - 1 downTo 0) {
                var d = digits[i] - '0'
                if (doubleDigit) {
                    d *= 2
                    if (d > 9) d -= 9
                }
                sum += d
                doubleDigit = !doubleDigit
            }
            return sum % 10 == 0
        }
    }

    val workingMemoryFlow: Flow<List<WorkingMemoryEntity>> = workingMemoryDao.getAll()

    suspend fun insertWorkingMemory(entity: WorkingMemoryEntity) {
        workingMemoryDao.insert(entity.copy(content = redactSensitiveData(entity.content)))
    }

    suspend fun saveWorkingMemory(content: String) {
        insertWorkingMemory(WorkingMemoryEntity(content = content))
    }

    val episodicMemoryFlow: Flow<List<EpisodicMemoryEntity>> = episodicMemoryDao.getAll()

    suspend fun insertEpisodicMemory(entity: EpisodicMemoryEntity) {
        episodicMemoryDao.insert(
            entity.copy(
                eventDescription = redactSensitiveData(entity.eventDescription),
                context = redactSensitiveData(entity.context)
            )
        )
    }

    suspend fun saveEpisodicMemory(eventDescription: String, context: String) {
        insertEpisodicMemory(EpisodicMemoryEntity(eventDescription = eventDescription, context = context))
    }

    val semanticMemoryFlow: Flow<List<SemanticMemoryEntity>> = semanticMemoryDao.getAll()

    suspend fun insertSemanticMemory(entity: SemanticMemoryEntity) {
        semanticMemoryDao.insert(
            entity.copy(
                concept = redactSensitiveData(entity.concept),
                definition = redactSensitiveData(entity.definition),
                relatedConcepts = redactSensitiveData(entity.relatedConcepts)
            )
        )
    }

    suspend fun deleteSemanticMemoryById(id: Int) {
        semanticMemoryDao.deleteById(id)
    }

    val proceduralMemoryFlow: Flow<List<ProceduralMemoryEntity>> = proceduralMemoryDao.getAll()

    suspend fun insertProceduralMemory(entity: ProceduralMemoryEntity) {
        proceduralMemoryDao.insert(
            entity.copy(
                skillName = redactSensitiveData(entity.skillName),
                steps = redactSensitiveData(entity.steps)
            )
        )
    }

    suspend fun deleteProceduralMemoryById(id: Int) {
        proceduralMemoryDao.deleteById(id)
    }

    suspend fun getProceduralSkillByName(skillName: String): ProceduralMemoryEntity? =
        proceduralMemoryDao.getBySkillName(skillName)

    suspend fun upsertProceduralSkill(skillName: String, stepsJson: String) {
        proceduralMemoryDao.deleteBySkillName(skillName)
        proceduralMemoryDao.insert(
            ProceduralMemoryEntity(
                skillName = skillName,
                steps = stepsJson,
                lastUsed = System.currentTimeMillis()
            )
        )
    }

    val priceWatchesFlow: Flow<List<PriceWatchEntity>> =
        priceHistoryDao?.observeAllWatches() ?: emptyFlow()

    suspend fun recordPriceSnapshots(snapshots: List<PriceSnapshotEntity>) {
        if (snapshots.isEmpty()) return
        priceHistoryDao?.insertSnapshots(snapshots)
    }

    suspend fun getLatestPriceSnapshot(normalizedQuery: String, platform: String): PriceSnapshotEntity? =
        priceHistoryDao?.getLatestSnapshot(normalizedQuery, platform)

    suspend fun savePriceWatch(
        goal: String,
        normalizedQuery: String,
        targetPriceInr: Double? = null,
        intervalHours: Int = 24,
        lastBestPriceInr: Double? = null
    ): Long {
        val dao = priceHistoryDao ?: return -1L
        return dao.insertWatch(
            PriceWatchEntity(
                goal = goal,
                normalizedQuery = normalizedQuery,
                targetPriceInr = targetPriceInr,
                intervalHours = intervalHours,
                lastBestPriceInr = lastBestPriceInr
            )
        )
    }

    suspend fun setPriceWatchActive(id: Int, active: Boolean) {
        priceHistoryDao?.setWatchActive(id, active)
    }

    suspend fun deletePriceWatch(id: Int) {
        priceHistoryDao?.deleteWatchById(id)
    }

    suspend fun recordCheckpoint(task: String, state: String, details: String = "") {
        val detailText = if (details.isNotBlank()) " - $details" else ""
        saveWorkingMemory("Checkpoint [$state] Task: '$task'$detailText")
    }

    suspend fun recordPlanStep(stepId: Int, description: String, status: String) {
        saveWorkingMemory("Step $stepId [$status]: $description")
    }

    suspend fun clearWorkingMemory() {
        workingMemoryDao.clear()
    }

    suspend fun clearEpisodicMemory() {
        episodicMemoryDao.clear()
    }

    suspend fun pruneOldMemory(retentionDays: Long = 30L) {
        val cutoff = System.currentTimeMillis() - (retentionDays * 24L * 60L * 60L * 1000L)
        workingMemoryDao.pruneOlderThan(cutoff)
        episodicMemoryDao.pruneOlderThan(cutoff)
    }

    /**
     * Atomically clears all 4 Room memory tiers without erasing user credentials/settings.
     */
    suspend fun getPreferredContact(alias: String): PreferredContactEntity? {
        val key = alias.lowercase().trim()
        if (key.isEmpty()) return null
        return preferredContactDao?.getByAlias(key)
    }

    suspend fun savePreferredContact(
        alias: String,
        displayName: String,
        phoneNumber: String,
        channel: String = "sim",
        simHint: String? = null
    ) {
        val key = alias.lowercase().trim()
        if (key.isEmpty() || phoneNumber.isBlank()) return
        preferredContactDao?.upsert(
            PreferredContactEntity(
                aliasKey = key,
                displayName = displayName,
                phoneNumber = phoneNumber,
                lastUsedChannel = channel,
                lastSimHint = simHint,
                lastCalledAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun purgeAllMemory() {
        val clearBlock: suspend () -> Unit = {
            workingMemoryDao.clear()
            episodicMemoryDao.clear()
            semanticMemoryDao.clear()
            proceduralMemoryDao.clear()
            preferredContactDao?.clear()
            priceHistoryDao?.clearSnapshots()
            priceHistoryDao?.clearWatches()
        }
        if (database != null) {
            database.withTransaction { clearBlock() }
        } else {
            clearBlock()
        }
    }

    /**
     * Completely resets both Room memory tiers and encrypted credentials/preferences.
     */
    suspend fun wipeAllDataAndCredentials() {
        purgeAllMemory()
        systemMemoryDataStore.wipeCredentialsAndSettings()
    }

    val themeModeFlow: Flow<String> = systemMemoryDataStore.themeModeFlow
    val notificationsEnabledFlow: Flow<Boolean> = systemMemoryDataStore.notificationsEnabledFlow
    val userNameFlow: Flow<String> = systemMemoryDataStore.userNameFlow

    suspend fun setThemeMode(mode: String) {
        systemMemoryDataStore.setThemeMode(mode)
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        systemMemoryDataStore.setNotificationsEnabled(enabled)
    }

    suspend fun setUserName(name: String) {
        systemMemoryDataStore.setUserName(name)
    }
}
