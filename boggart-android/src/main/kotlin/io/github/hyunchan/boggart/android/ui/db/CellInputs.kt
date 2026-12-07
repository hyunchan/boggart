package io.github.hyunchan.boggart.android.ui.db

import io.github.hyunchan.boggart.control.DbColumn
import io.github.hyunchan.boggart.control.DbValue

/** 칸에 넣을 값의 저장 클래스. BLOB은 화면에서 고치지 않는다. */
internal enum class CellType { Integer, Real, Text, Null }

/** 행 편집 칸의 입력 변환. 화면과 테스트가 함께 쓴다. */
internal object CellInputs {
    /** 칸을 처음 열 때의 타입. 지금 값의 저장 클래스를 따르고, NULL이면 선언한 타입의 친화도를 따른다. BLOB이면 null. */
    fun initialType(value: DbValue, column: DbColumn?): CellType? = when (value) {
        is DbValue.Integer -> CellType.Integer
        is DbValue.Real -> CellType.Real
        is DbValue.Text -> CellType.Text
        is DbValue.Blob -> null
        DbValue.Null -> affinity(column?.type.orEmpty())
    }

    /** 고를 수 있는 타입. NOT NULL 열에는 NULL을 두지 않는다. */
    fun types(column: DbColumn?): List<CellType> = if (column?.notNull == true) CellType.entries - CellType.Null else CellType.entries

    fun text(value: DbValue): String = when (value) {
        is DbValue.Integer -> value.value.toString()
        is DbValue.Real -> value.value.toString()
        is DbValue.Text -> value.value
        is DbValue.Blob, DbValue.Null -> ""
    }

    /** [text]를 [type] 값으로. 맞지 않으면 null. */
    fun parse(type: CellType, text: String): DbValue? = when (type) {
        CellType.Integer -> text.trim().toLongOrNull()?.let(DbValue::Integer)
        CellType.Real -> text.trim().toDoubleOrNull()?.takeIf { !it.isNaN() }?.let(DbValue::Real)
        CellType.Text -> DbValue.Text(text)
        CellType.Null -> DbValue.Null
    }

    /** SQLite의 열 친화도 규칙(선언한 타입 이름에 든 글자)을 따른다. NUMERIC 친화도는 정수로 본다. */
    private fun affinity(declared: String): CellType {
        val type = declared.uppercase()
        return when {
            "INT" in type -> CellType.Integer
            "CHAR" in type || "CLOB" in type || "TEXT" in type -> CellType.Text
            "REAL" in type || "FLOA" in type || "DOUB" in type -> CellType.Real
            type.isEmpty() || "BLOB" in type -> CellType.Text
            else -> CellType.Integer
        }
    }
}
