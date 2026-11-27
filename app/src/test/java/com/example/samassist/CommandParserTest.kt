package com.example.samassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandParserTest {

    private fun p(s: String) = CommandParser.parse(s)

    @Test fun ignoresSpeechWithoutWakeWord() {
        assertNull(p("open youtube"))
        assertNull(p("same here really"))
        assertNull(p("some people say hello"))
    }

    @Test fun wakeVariants() {
        assertEquals(Command.Ping, p("sam"))
        assertEquals(Command.OpenApp("youtube"), p("Hey Sam, open YouTube"))
        assertEquals(Command.OpenApp("you tube"), p("same open you tube")) // Vosk mishearing
        assertEquals(Command.Media(MediaAction.PAUSE), p("some pause the video"))
        assertNull(p("same blah blah")) // loose wake + unknown command is ignored
    }

    @Test fun openStripsArticleAndApp() {
        assertEquals(Command.OpenApp("camera"), p("sam open the camera app"))
    }

    @Test fun media() {
        assertEquals(Command.Play, p("sam play the video"))
        assertEquals(Command.Play, p("sam play"))
        assertEquals(Command.Media(MediaAction.PAUSE), p("sam pause"))
        assertEquals(Command.Media(MediaAction.NEXT), p("sam next video"))
        assertEquals(Command.Media(MediaAction.PREVIOUS), p("sam previous song"))
        assertEquals(Command.Stop, p("sam stop"))
        assertEquals(Command.StopListening, p("sam stop listening"))
    }

    @Test fun playSearch() {
        assertEquals(Command.PlaySearch("funny cats", "youtube"), p("sam play funny cats on youtube"))
        assertEquals(Command.PlaySearch("jazz", "spotify"), p("sam play some jazz on spotify"))
        assertEquals(Command.PlaySearch("ed sheeran", null), p("sam play ed sheeran"))
        assertEquals(Command.PlaySearch("cooking videos", "youtube"), p("sam search youtube for cooking videos"))
        assertEquals(Command.PlaySearch("football", "youtube"), p("sam watch football"))
    }

    @Test fun tapping() {
        assertEquals(Command.Tap("search button"), p("sam tap on the search button"))
        assertEquals(Command.TapNumber(3), p("sam tap 3"))
        assertEquals(Command.TapNumber(3), p("sam tap three"))
        assertEquals(Command.TapNumber(21), p("sam tap number twenty one"))
        assertEquals(Command.TapNumber(7), p("sam seven"))
        assertEquals(Command.ShowNumbers, p("sam show numbers"))
        assertEquals(Command.Tap("for you"), p("sam tap for you")) // "for" alone isn't a number
    }

    @Test fun volumeSwipeAndPhone() {
        assertEquals(Command.Volume(VolumeAction.UP), p("sam volume up"))
        assertEquals(Command.Volume(VolumeAction.MUTE), p("sam mute"))
        assertEquals(Command.Swipe(SwipeDirection.UP), p("sam swipe up"))
        assertEquals(Command.Flashlight(true), p("sam turn on the flashlight"))
        assertEquals(Command.Screenshot, p("sam take a screenshot"))
        assertEquals(Command.Time, p("sam what time is it"))
        assertEquals(Command.Battery, p("sam battery"))
        assertEquals(Command.WebSearch("weather tomorrow"), p("sam search for weather tomorrow"))
    }

    @Test fun timers() {
        assertEquals(Command.Timer(300), p("sam set a timer for 5 minutes"))
        assertEquals(Command.Timer(1500), p("sam set a timer for twenty five minutes"))
        assertEquals(Command.Timer(120), p("sam two minute timer"))
        assertEquals(Command.Timer(3600), p("sam set a timer for an hour"))
        assertEquals(Command.Timer(30), p("sam timer thirty seconds"))
    }

    @Test fun politeness() {
        assertEquals(Command.OpenApp("whatsapp"), p("sam can you please open whatsapp please"))
    }

    @Test fun requestForAi() {
        assertEquals("Message Mum saying I'm late", CommandParser.requestAfterWake("Hey Sam, Message Mum saying I'm late"))
        assertEquals("turn on dark mode", CommandParser.requestAfterWake("sam turn on dark mode"))
        assertNull(CommandParser.requestAfterWake("samsung is a brand"))
        assertNull(CommandParser.requestAfterWake("open youtube"))
    }

    @Test fun typing() {
        assertEquals(Command.TypeText("Hello there!"), p("Sam, type Hello there!"))
    }
}
