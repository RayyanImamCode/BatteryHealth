package com.batteryhealth.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the migration that Room generated on a real SQLite database with the exported version 2 schema. */
class MigrationTest {
    private val db = BundledSQLiteDriver().open(":memory:")

    @After fun close() = db.close()

    private fun createVersion(connection: SQLiteConnection, version: Int) {
        val schema = JSONObject(File("schemas/com.batteryhealth.data.db.BatteryDatabase/$version.json").readText())
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            fun sql(source: JSONObject) = source.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName"))
            connection.execSQL(sql(entity))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) connection.execSQL(sql(indices.getJSONObject(j)))
        }
    }

    private fun rows(connection: SQLiteConnection, sql: String): List<List<String?>> = connection.prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }

    private val tables = listOf("battery_samples", "battery_sessions", "internal_resistance_samples", "diagnostic_logs")

    private fun insertVersion2Rows() {
        // One precise 4.000 V, one other value and one row with everything unknown.
        db.execSQL(
            "INSERT INTO battery_samples VALUES (1, 1000, 61.0, 'CHARGING', 4, 4000.0, -574, 574.0, 4.592, 27.6, 1, 3836000, 2), " +
                "(2, 2000, 60.0, 'DISCHARGING', 4, 4048.0, 400, -400.0, -3.2384, 27.5, 0, 3800000, 0), " +
                "(7, 3000, NULL, 'UNKNOWN', NULL, NULL, NULL, NULL, NULL, NULL, 0, NULL, 0)",
        )
        db.execSQL(
            "INSERT INTO battery_sessions VALUES (10, 'DISCHARGE', 1, 2, 97.0, 20.0, 4372.9, 17.36, 9.5, 38.1, -300.5, 0.395, " +
                "73.0, 0, NULL, NULL, NULL, 0, 0, 5, 1, 2, 3.5, 4, 5, 6.5, 1)",
        )
        db.execSQL("INSERT INTO internal_resistance_samples VALUES (1, 5, 50.0, 25.0, 60.5)")
        db.execSQL("INSERT INTO diagnostic_logs VALUES (1, 5, 'SVC_FOREGROUND', 'started')")
    }

    @Test fun `2 to 3 keeps every row and marks none as truncated`() {
        createVersion(db, 2)
        insertVersion2Rows()
        val before = tables.associateWith { rows(db, "SELECT * FROM $it ORDER BY id") }
        assertEquals(listOf(3, 1, 1, 1), before.values.map { it.size })

        BatteryDatabase_AutoMigration_2_3_Impl().migrate(db)

        val after = tables.associateWith { rows(db, "SELECT * FROM $it ORDER BY id") }
        // The new column is the last one and 0 (false) in every old row, including the real 4.000 V.
        assertEquals(before.getValue("battery_samples").map { it + "0" }, after.getValue("battery_samples"))
        tables.drop(1).forEach { assertEquals(it, before[it], after[it]) }
    }

    @Test fun `2 to 3 gives exactly the schema of a new install`() {
        createVersion(db, 2)
        BatteryDatabase_AutoMigration_2_3_Impl().migrate(db)
        val fresh = BundledSQLiteDriver().open(":memory:")
        try {
            createVersion(fresh, 3)
            tables.forEach { table ->
                fun columns(c: SQLiteConnection) =
                    rows(c, "SELECT name, type, \"notnull\", pk FROM pragma_table_info('$table')").toSet()
                fun indices(c: SQLiteConnection) =
                    rows(c, "SELECT name, sql FROM sqlite_master WHERE type = 'index' AND tbl_name = '$table'").toSet()
                assertEquals(columns(fresh), columns(db))
                assertEquals(indices(fresh), indices(db))
            }
        } finally {
            fresh.close()
        }
    }

    @Test fun `no code path may drop the database`() {
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.map { it.readText() }.toList()
        assertTrue(sources.any { "Room.databaseBuilder" in it })
        assertFalse(sources.any { "fallbackToDestructiveMigration" in it })
    }
}
