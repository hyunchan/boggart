package io.github.hyunchan.boggart.android

/**
 * Boggart 모듈끼리만 쓰는 API. 앱 코드에서 부르지 않는다. release용 no-op에는 없으므로 앱이 부르면 release 빌드가 깨진다.
 */
@RequiresOptIn(message = "Only Boggart modules use this. Apps don't call it.", level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
public annotation class InternalBoggartApi
