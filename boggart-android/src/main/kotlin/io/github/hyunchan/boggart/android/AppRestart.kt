package io.github.hyunchan.boggart.android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.io.File

/**
 * 앱을 다시 시작한다. 시작할 때만 읽는 값(Application·싱글턴이 처음 한 번 읽는 SharedPreferences 등)을 바꾼 뒤 확인할 때 쓴다.
 *
 * 앱 프로세스 안에서 자기를 죽이고 다시 띄우면, 새 화면이 아직 죽어 가는 프로세스에서 뜨는 경쟁이 생긴다.
 * 그래서 별도 프로세스의 [RestartActivity]가 앱 프로세스를 죽이고 그것이 사라진 걸 확인한 뒤 런처 Activity를 띄운다.
 */
internal object AppRestart {
    const val EXTRA_PID = "io.github.hyunchan.boggart.android.extra.PID"

    /**
     * 지금 다시 시작할 수 있는지. 앱이 화면에 보이고 런처 Activity가 있어야 한다.
     * Android 10부터 백그라운드 앱은 Activity를 띄울 수 없어, 죽인 뒤 다시 띄우지 못할 수 있기 때문이다.
     */
    fun canRestart(app: Application): Boolean = isVisible() && app.packageManager.getLaunchIntentForPackage(app.packageName) != null

    /** [canRestart]면 [delayMs] 뒤에 다시 시작하고 true. 원격 제어는 응답이 나간 뒤 프로세스가 죽도록 잠깐 미룬다. */
    fun restartLater(app: Application, delayMs: Long): Boolean {
        if (!canRestart(app)) return false
        Handler(Looper.getMainLooper()).postDelayed({ restart(app) }, delayMs)
        return true
    }

    /** 바로 다시 시작한다. 화면 버튼처럼 앱이 보이는 게 확실할 때 부른다. */
    fun restart(app: Application) {
        app.startActivity(
            Intent(app, RestartActivity::class.java)
                .putExtra(EXTRA_PID, Process.myPid())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        )
    }

    /** 이 프로세스가 사용자에게 보이는 화면을 갖고 있는지. Activity를 추적하지 않아도 시스템이 매긴 중요도로 안다. */
    private fun isVisible(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }
}

/**
 * [AppRestart]의 중계 화면. 매니페스트에서 `:boggart_restart` 프로세스로 띄워 앱 프로세스와 함께 죽지 않는다.
 * 그리지 않고 바로 끝난다.
 */
internal class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(AppRestart.EXTRA_PID, -1)
        if (pid > 0 && pid != Process.myPid()) {
            Process.killProcess(pid)
            awaitDeath(pid)
        }
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        finish()
        // 이 프로세스는 중계만 하므로 남기지 않는다.
        Process.killProcess(Process.myPid())
    }

    /** 프로세스가 사라질 때까지 잠깐 기다린다. 보통 수십 ms면 끝나고, 늦어도 [DEATH_TIMEOUT_MS] 뒤에는 진행한다. */
    private fun awaitDeath(pid: Int) {
        val deadline = SystemClock.uptimeMillis() + DEATH_TIMEOUT_MS
        while (File("/proc/$pid").exists() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(POLL_MS)
    }

    private companion object {
        const val DEATH_TIMEOUT_MS = 2_000L
        const val POLL_MS = 20L
    }
}
