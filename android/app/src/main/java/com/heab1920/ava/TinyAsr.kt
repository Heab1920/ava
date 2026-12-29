package com.heab1920.ava
object TinyAsr {
    init { System.loadLibrary("ava_jni") }
    external fun nativeLoad(asr: String, vad: String, para: String): String
    /** beam: 1 = greedy (fastest) … 4 = TinyASR default (most accurate). */
    external fun nativeNewFile(lang: String, keywords: String, beam: Int): String
    external fun nativePush(pcm: FloatArray)
    external fun nativePushRange(pcm: FloatArray, offset: Int, length: Int)
    external fun nativeNext(): String?
    external fun nativeFinish()
    external fun nativeProgress(): Float
    external fun nativePosition(): Float
    external fun nativeFreeFile()
}
data class Word(val text: String, val start: Double, val end: Double)
data class HistoryItem(val id: Long, val name: String, val uri: String, val lang: String, val durationSec: Double, val date: Long, val words: List<Word>) {
    val text: String get() = words.joinToString(" ") { it.text }.replace(" \n", "\n").trim()
}
