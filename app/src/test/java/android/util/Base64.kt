package android.util

/** Android's own only returns null in JVM tests, so a stored login would not survive there. */
object Base64 {
    const val NO_WRAP = 2

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String = java.util.Base64.getEncoder().encodeToString(input)

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray = java.util.Base64.getDecoder().decode(str)
}
