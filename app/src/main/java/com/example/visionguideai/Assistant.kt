package com.example.visionguideai

import android.content.Context
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.Random

/** Small offline "friend" personality: greetings, small talk, time, date, battery, jokes. */
class Assistant(private val context: Context) {
    private val prefs = context.getSharedPreferences("visionguide", Context.MODE_PRIVATE)
    private val random = Random()

    val userName: String? get() = prefs.getString("user_name", null)?.takeIf { it.isNotBlank() }

    private fun pick(vararg options: String): String = options[random.nextInt(options.size)]
    private fun withName(text: String): String = userName?.let { "$text, $it" } ?: text

    fun greetingForNow(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            hour < 12 -> "Good morning"
            hour < 17 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    /** Returns a reply for casual conversation, or null if the sentence is not small talk. */
    fun reply(raw: String): String? {
        val c = raw.lowercase(Locale.getDefault()).trim()
        fun has(vararg words: String) = words.any { Regex("\\b" + it + "\\b").containsMatchIn(c) }

        Regex("(?:my name is|call me|this is)\\s+([a-z]+)").find(c)?.let {
            val name = it.groupValues[1].replaceFirstChar { ch -> ch.uppercase() }
            prefs.edit().putString("user_name", name).apply()
            return pick("Nice to meet you, $name. I will remember that.", "Lovely to meet you, $name.")
        }
        if (has("how are you", "how do you do", "how is it going")) {
            return pick("I am doing great, thanks for asking. How are you?", "Feeling good and ready to help. And you?")
        }
        if (has("i am fine", "i'm fine", "i am good", "i'm good", "i am great", "i'm great")) {
            return pick("That is wonderful to hear.", "Glad you are doing well.")
        }
        if (has("hi", "hello", "hey", "namaste", "good morning", "good afternoon", "good evening")) {
            return withName(pick(greetingForNow(), "Hello", "Hi there")) + ". How can I help?"
        }
        if (has("your name", "who are you")) {
            return "I am Vision, your VisionGuide assistant. I help you see and move around using your phone camera."
        }
        if (has("who made you", "who created you", "who built you")) {
            return "I was built as a college project to help blind and low vision people. I hope I make you proud."
        }
        if (has("what can you do", "what do you do", "your features")) {
            return "I can guide your walking, find objects, read text, read rupee notes, give directions, and call your emergency contact. Or we can just chat."
        }
        if (has("thank you", "thanks", "thank")) {
            return pick("You are welcome.", "Happy to help.", "Anytime.")
        }
        if (has("good job", "well done", "you are great", "you are smart", "you are awesome")) {
            return pick("Thank you, that makes me happy.", "That is kind of you to say.")
        }
        if (has("joke", "make me laugh", "funny")) {
            return pick(
                "Why did the phone wear glasses? It lost its contacts.",
                "I told my camera a joke. It did not react, but it got the picture.",
                "Why was the computer cold? It left its Windows open."
            )
        }
        if (has("what time", "time is it", "current time")) {
            return "It is " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()) + "."
        }
        if (has("what date", "today's date", "what day", "which day")) {
            return "Today is " + SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date()) + "."
        }
        if (has("battery")) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return "Your battery is at $level percent."
        }
        if (has("i am sad", "i'm sad", "i feel sad", "i am lonely", "i'm lonely", "i feel low", "i am upset", "i'm upset")) {
            return "I am sorry you feel that way. I am here with you. Talking to a friend or family member can help too."
        }
        if (has("i am tired", "i'm tired", "i am bored", "i'm bored")) {
            return pick("Take a little break, you deserve it. Want to hear a joke?", "I understand. Shall I tell you a joke?")
        }
        if (has("i love you")) return "That is sweet. I am always happy to help you."
        if (has("good night")) return withName("Good night") + ". Sleep well."
        return null
    }
}
