package io.github.hyunchan.boggart.room

import androidx.room.RoomDatabase

/** release용 no-op. 등록하지 않고 같은 인스턴스를 돌려준다. */
@Suppress("UNUSED_PARAMETER")
public fun <T : RoomDatabase> T.withBoggart(name: String? = null): T = this
