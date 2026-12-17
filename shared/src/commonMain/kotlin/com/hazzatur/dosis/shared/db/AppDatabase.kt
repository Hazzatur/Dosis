package com.hazzatur.dosis.shared.db

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

@Database(
    entities = [
        PrescriptionEntity::class,
        MedicationEntity::class,
        DoseEntity::class,
        VitalEntity::class,
        InstructionEntity::class,
        AppointmentEntity::class,
        PersonEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medications(): MedicationDao
    abstract fun doses(): DoseDao
    abstract fun vitals(): VitalDao
    abstract fun prescriptions(): PrescriptionDao
    abstract fun instructions(): InstructionDao
    abstract fun appointments(): AppointmentDao
    abstract fun people(): PersonDao

    companion object {
        const val FILE_NAME = "dosis.db"

        /**
         * Every schema migration, for `Room.databaseBuilder(...).addMigrations(*AppDatabase.MIGRATIONS)`.
         * Never use a destructive fallback: a missing migration must fail loudly, not wipe the patient's history.
         */
        val MIGRATIONS: Array<Migration> get() = arrayOf(Migrations.V1_TO_V2, Migrations.V2_TO_V3)
    }
}

/** Hand-written migrations (manual, not AutoMigration, so the data backfill is explicit and tested). */
object Migrations {
    /**
     * v0.2 -> v0.3: a logged dose remembers the amount and unit it was logged with.
     *  - two nullable columns on `dose` (added at the end; existing rows are untouched);
     *  - local backfill: every logged row (TAKEN / SKIPPED / UNKNOWN) gets its medication's CURRENT amount and
     *    unit, which is exactly what v0.2 showed for it. Stamps and dirty flags are NOT changed (this is a local
     *    format change, not a user edit, so nothing is re-synced and last-write-wins is unaffected).
     */
    val V1_TO_V2: Migration = object : Migration(1, 2) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.execSQL("ALTER TABLE `dose` ADD COLUMN `amount` REAL")
            connection.execSQL("ALTER TABLE `dose` ADD COLUMN `amountUnit` TEXT")
            connection.execSQL(
                """
                UPDATE `dose` SET
                    `amount` = (SELECT m.`doseAmount` FROM `medication` m WHERE m.`id` = `dose`.`medicationId`),
                    `amountUnit` = (SELECT m.`doseUnit` FROM `medication` m WHERE m.`id` = `dose`.`medicationId`)
                WHERE `status` IN ('TAKEN', 'SKIPPED', 'UNKNOWN')
                    AND `amount` IS NULL
                    AND EXISTS (SELECT 1 FROM `medication` m WHERE m.`id` = `dose`.`medicationId`)
                """.trimIndent()
            )
        }
    }
    /**
     * v0.6 -> v0.7: people. O(1) on purpose (it can run inside the alarm receiver's budget, and a phone that is
     * upgraded without being opened must still ring):
     *  - `CREATE TABLE person` (createSql copied from schemas/.../3.json);
     *  - 16 × `ADD COLUMN` with constant defaults (SQLite rewrites no rows): every existing row belongs to the
     *    default person with person stamp (0, '') and no group;
     *  - one default person row: blank name, stamp 0, clean (never pushed until renamed; any stamp beats it;
     *    `anySynced` ignores it).
     * No UPDATE, no backfill, no index. Stamps and dirty flags of existing rows are untouched, so nothing is
     * re-pushed. The DEFAULT literals must equal 3.json's `defaultValue`s exactly, or Room's validation throws on
     * every open (MigrationTest checks it with runMigrationsAndValidate).
     */
    val V2_TO_V3: Migration = object : Migration(2, 3) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.execSQL(PERSON_CREATE_SQL)
            for (table in listOf("prescription", "medication", "vital", "instruction", "appointment")) {
                connection.execSQL("ALTER TABLE `$table` ADD COLUMN `personId` TEXT NOT NULL DEFAULT 'person-default'")
                connection.execSQL("ALTER TABLE `$table` ADD COLUMN `personAt` INTEGER NOT NULL DEFAULT 0")
                connection.execSQL("ALTER TABLE `$table` ADD COLUMN `personBy` TEXT NOT NULL DEFAULT ''")
            }
            connection.execSQL("ALTER TABLE `medication` ADD COLUMN `groupName` TEXT NOT NULL DEFAULT ''")
            connection.execSQL(
                "INSERT OR IGNORE INTO `person` (`id`, `name`, `label`, `colorArgb`, `sortOrder`, `createdAt`, " +
                    "`updatedAt`, `updatedBy`, `deleted`, `dirty`) VALUES ('person-default', '', '', NULL, 0, 0, 0, '', 0, 0)"
            )
        }
    }

    /** From schemas/com.hazzatur.dosis.shared.db.AppDatabase/3.json (`person` createSql), verbatim. */
    internal const val PERSON_CREATE_SQL =
        "CREATE TABLE IF NOT EXISTS `person` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `label` TEXT NOT NULL, " +
            "`colorArgb` INTEGER, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
            "`updatedBy` TEXT NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))"
}


@Suppress("KotlinNoActualForExpect")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
    override fun initialize(): AppDatabase
}
