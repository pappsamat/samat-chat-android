package hu.samat.chat

object AppState {
    @Volatile var isInForeground: Boolean = false
    @Volatile var activeChatId: String? = null
}
