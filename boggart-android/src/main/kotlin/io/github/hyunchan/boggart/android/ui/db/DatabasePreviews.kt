package io.github.hyunchan.boggart.android.ui.db

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.hyunchan.boggart.android.ui.common.BoggartTheme
import io.github.hyunchan.boggart.control.DbColumn
import io.github.hyunchan.boggart.control.DbTable
import io.github.hyunchan.boggart.control.DbValue

private val USER_COLUMNS = listOf(
    DbColumn("id", "INTEGER", notNull = true, primaryKey = 1, defaultValue = null),
    DbColumn("name", "TEXT", notNull = true, primaryKey = 0, defaultValue = null),
    DbColumn("premium", "INTEGER", notNull = true, primaryKey = 0, defaultValue = "0"),
    DbColumn("score", "REAL", notNull = false, primaryKey = 0, defaultValue = null),
    DbColumn("avatar", "BLOB", notNull = false, primaryKey = 0, defaultValue = null),
)

private val PREVIEW_TABLES = DatabaseState(
    name = "app.db",
    loading = false,
    changed = true,
    tables = listOf(
        DbTable("post", view = false, withoutRowId = false, columns = USER_COLUMNS.take(3), rows = 1_204),
        DbTable("recent_post", view = true, withoutRowId = false, columns = USER_COLUMNS.take(2), rows = null),
        DbTable("user", view = false, withoutRowId = false, columns = USER_COLUMNS, rows = 3),
    ),
)

private val PREVIEW_ROWS = TableState(
    database = "app.db",
    table = "user",
    loading = false,
    info = DbTable("user", view = false, withoutRowId = false, columns = USER_COLUMNS, rows = 120),
    offset = 50,
    columns = USER_COLUMNS.map { it.name },
    rows = listOf(
        listOf(DbValue.Integer(51), DbValue.Text("Ann"), DbValue.Integer(1), DbValue.Real(4.5), DbValue.Blob(ByteArray(2048))),
        listOf(DbValue.Integer(52), DbValue.Text("Bob\nSmith"), DbValue.Integer(0), DbValue.Null, DbValue.Null),
        listOf(DbValue.Integer(53), DbValue.Text("Cy"), DbValue.Integer(0), DbValue.Real(0.0), DbValue.Null),
    ),
    rowIds = listOf(51, 52, 53),
)

@Preview(name = "데이터베이스 · 라이트 · 바뀜", widthDp = 380, heightDp = 480)
@Composable
private fun DatabasePreview() {
    BoggartTheme { DatabaseContent(PREVIEW_TABLES, onBack = {}, onOpenTable = {}, onIntent = {}) }
}

@Preview(name = "데이터베이스 · 다크 · 열 수 없음", widthDp = 380, heightDp = 320, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DatabaseUnavailablePreview() {
    BoggartTheme {
        DatabaseContent(
            DatabaseState("cache", loading = false, error = "Room databases built with setDriver() aren't supported yet."),
            onBack = {},
            onOpenTable = {},
            onIntent = {},
        )
    }
}

@Preview(name = "테이블 행 · 라이트 · 페이지", widthDp = 380, heightDp = 480)
@Composable
private fun TablePreview() {
    BoggartTheme { TableContent(PREVIEW_ROWS, onBack = {}, onIntent = {}) }
}

@Preview(name = "테이블 행 · 다크 · 뷰", widthDp = 380, heightDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ViewPreview() {
    BoggartTheme {
        TableContent(
            PREVIEW_ROWS.copy(table = "recent_post", info = PREVIEW_ROWS.info?.copy(view = true, rows = null), rowIds = null, offset = 0),
            onBack = {},
            onIntent = {},
        )
    }
}
