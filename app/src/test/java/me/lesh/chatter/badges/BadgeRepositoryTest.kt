package me.lesh.chatter.badges

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.net.ChatterBadge
import me.lesh.chatter.net.ChatterBadgeApi
import me.lesh.chatter.net.ChatterBadges
import me.lesh.chatter.net.ChatterContributors
import me.lesh.chatter.net.ChatterSupporters
import me.lesh.chatter.net.ChatterinoBadge
import me.lesh.chatter.net.ChatterinoBadges
import me.lesh.chatter.net.FfzBadge
import me.lesh.chatter.net.FfzBadges
import me.lesh.chatter.net.FfzRoom
import me.lesh.chatter.net.FfzRoomInfo
import me.lesh.chatter.net.HelixBadgeSet
import me.lesh.chatter.net.HelixBadgeVersion
import me.lesh.chatter.net.NotLoggedInException
import me.lesh.chatter.net.ServiceTrouble
import me.lesh.chatter.net.ThirdPartyBadgeApi
import me.lesh.chatter.net.TwitchBadgeApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.random.Random

/** The badge repository against lists that may not answer. */
class BadgeRepositoryTest {
    private val twitch = FakeTwitchBadges()
    private val others = FakeOtherClients()
    private val chatter = FakeChatterApi()
    private val trouble = ServiceTrouble()
    private var clock = 1_789_992_000_000L
    private var online = true
    private var switchedOn = BadgeProvider.entries.toSet()

    @get:Rule val folder = TemporaryFolder()
    private val badges = BadgeRepository(twitch, others, chatter, supporterTitle = { "Supporter" }, contributorTitle = { "Contributor" }, trouble, online = { online }, switchedOn = { switchedOn }) { clock }

    // ---- the fakes --------------------------------------------------------------------------

    private class FakeTwitchBadges : TwitchBadgeApi {
        var global: List<HelixBadgeSet>? = listOf(badgeSet("subscriber", "0", "Subscriber"))
        var channel: List<HelixBadgeSet>? = listOf(badgeSet("subscriber", "0", "Subscriber of this channel"))
        var globalCalls = 0
        var channelCalls = 0
        var globalGate: CompletableDeferred<Unit>? = null
        var channelGate: CompletableDeferred<Unit>? = null
        var loggedIn = true

        override suspend fun globalBadges(): List<HelixBadgeSet> {
            if (!loggedIn) throw NotLoggedInException()
            globalCalls++
            globalGate?.await()
            return global ?: throw IOException("Twitch is down")
        }

        override suspend fun channelBadges(channelId: String): List<HelixBadgeSet> {
            if (!loggedIn) throw NotLoggedInException()
            channelCalls++
            channelGate?.await()
            return channel ?: throw IOException("Twitch is down")
        }

        companion object {
            fun badgeSet(setId: String, version: String, title: String) = HelixBadgeSet(
                setId = setId,
                versions = listOf(HelixBadgeVersion(id = version, title = title, url2x = "https://static-cdn.jtvnw.net/badges/v1/$setId/2")),
            )
        }
    }

    private class FakeOtherClients : ThirdPartyBadgeApi {
        var chatterino: List<String>? = listOf("42")
        var chatterinoCalls = 0
        /** Wearers of FFZ's supporter badge, unsorted as FFZ sends them; null makes FFZ unreachable. */
        var ffzSupporters: LongArray? = longArrayOf(900, 77, 300)
        var ffzCalls = 0
        var ffzRoom: FfzRoom? = null
        var ffzRoomCalls = 0

        override suspend fun ffzRoom(channelId: String): FfzRoom? {
            ffzRoomCalls++
            return ffzRoom
        }

        override suspend fun ffzBadges(): FfzBadges {
            ffzCalls++
            val users = ffzSupporters ?: throw IOException("FFZ is down")
            val supporter = FfzBadge(
                id = 3,
                name = "supporter",
                title = "FFZ Supporter",
                color = "#755000",
                urls = mapOf("1" to "https://cdn.frankerfacez.com/badge/3/1", "2" to "https://cdn.frankerfacez.com/badge/3/2"),
            )
            val elsewhere = FfzBadge(id = 9, name = "elsewhere", urls = mapOf("2" to "https://example.com/badge.png"))
            return FfzBadges(listOf(supporter, elsewhere), mapOf("3" to users, "9" to longArrayOf(77)))
        }

        override suspend fun chatterinoBadges(): ChatterinoBadges {
            chatterinoCalls++
            val users = chatterino ?: throw IOException("Chatterino is down")
            return ChatterinoBadges(listOf(ChatterinoBadge(tooltip = "Chatterino Fan", image2 = "https://fourtf.com/chatterino/badges/fan.png", users = users)))
        }
    }

    private class FakeChatterApi : ChatterBadgeApi {
        /** Null makes the API unreachable. */
        var supporters: List<String>? = listOf("7")
        /** Null makes this list unreachable. */
        var contributors: List<String>? = listOf("8")
        var badges = listOf(
            ChatterBadge(
                id = "chatter",
                title = "Chatter",
                images = mapOf(
                    "dark" to mapOf("1x" to "/badges/chatter/dark/1x.png", "2x" to "/badges/chatter/dark/2x.png"),
                    "light" to mapOf("1x" to "/badges/chatter/light/1x.png", "2x" to "/badges/chatter/light/2x.png"),
                ),
            ),
            ChatterBadge(
                id = "contributor",
                title = "Chatter Contributor",
                images = mapOf(
                    "dark" to mapOf("2x" to "/badges/contributor/dark/2x.png"),
                    "light" to mapOf("2x" to "/badges/contributor/light/2x.png"),
                ),
            ),
        )
        var supporterCalls = 0
        var contributorCalls = 0
        var badgeCalls = 0

        override suspend fun supporters(): ChatterSupporters {
            supporterCalls++
            return ChatterSupporters(supporters ?: throw IOException("the API is down"))
        }

        override suspend fun contributors(): ChatterContributors {
            contributorCalls++
            return ChatterContributors(contributors ?: throw IOException("the list is down"))
        }

        override suspend fun badges(): ChatterBadges {
            badgeCalls++
            return ChatterBadges(badges)
        }

        override fun imageUrl(path: String) = "https://api.lesh.me$path"
    }

    // ---- reading the tag ----------------------------------------------------------------------

    @Test
    fun theChannelsOwnVersionOfABadgeWinsOverTheGlobalOne() = runTest {
        badges.loadGlobal()
        badges.loadChannel("22484632")

        val here = badges.resolve("22484632", "subscriber/0", userId = null)
        assertEquals(listOf("Subscriber of this channel"), here.map { it.title })

        val elsewhere = badges.resolve("999", "subscriber/0", userId = null)
        assertEquals(listOf("Subscriber"), elsewhere.map { it.title })
    }

    @Test
    fun modsAndVipsWearThePictureTheirChannelPickedOnFfz() = runTest {
        twitch.global = MOD_AND_VIP
        badges.loadGlobal()
        badges.ffzRoom("1", FfzRoomInfo(modUrls = mapOf("2" to "https://cdn.frankerfacez.com/room-badge/mod/id/1/v/a/2")))

        val mod = badges.resolve("1", "moderator/1,vip/1", userId = null)
        assertEquals("https://cdn.frankerfacez.com/room-badge/mod/id/1/v/a/2", mod[0].url)
        assertEquals("Moderator", mod[0].title)
        // Without a VIP picture of its own, the channel keeps Twitch's.
        assertEquals("https://static-cdn.jtvnw.net/badges/v1/vip/2", mod[1].url)
        assertEquals("https://static-cdn.jtvnw.net/badges/v1/moderator/2", badges.resolve("2", "moderator/1", userId = null).single().url)

        badges.ffzChannelBadges = false
        assertEquals("https://static-cdn.jtvnw.net/badges/v1/moderator/2", badges.resolve("1", "moderator/1", userId = null).single().url)
        badges.ffzChannelBadges = true
        badges.enabled = BadgeProvider.entries.toSet() - BadgeProvider.Ffz
        assertEquals("https://static-cdn.jtvnw.net/badges/v1/moderator/2", badges.resolve("1", "moderator/1", userId = null).single().url)
    }

    @Test
    fun theRoomIsAskedForOnlyWhileTheEmoteRepositoryDoesNotAskForIt() = runTest {
        twitch.global = MOD_AND_VIP
        others.ffzRoom = FfzRoom(room = FfzRoomInfo(vipBadge = mapOf("2" to "https://cdn.frankerfacez.com/room-badge/vip/id/1/v/b/2")))
        badges.loadGlobal()
        badges.loadChannel("1")
        assertEquals(1, others.ffzRoomCalls)
        assertEquals("https://cdn.frankerfacez.com/room-badge/vip/id/1/v/b/2", badges.resolve("1", "vip/1", userId = null).single().url)

        val withEmotes = BadgeRepository(twitch, others, chatter, supporterTitle = { "Supporter" }, contributorTitle = { "Contributor" }, trouble, ffzRoomFromEmotes = { true }) { clock }
        withEmotes.loadChannel("1")
        assertEquals(1, others.ffzRoomCalls)

        // The emote repository does not load a partner, so it is asked here, once until it is removed.
        repeat(2) { withEmotes.loadChannel("2", partner = true) }
        assertEquals(2, others.ffzRoomCalls)
        withEmotes.removeChannel("2")
        withEmotes.loadChannel("2", partner = true)
        assertEquals(3, others.ffzRoomCalls)
    }

    private companion object {
        val MOD_AND_VIP = listOf(FakeTwitchBadges.badgeSet("moderator", "1", "Moderator"), FakeTwitchBadges.badgeSet("vip", "1", "VIP"))
    }

    @Test
    fun aBadgeNobodyKnowsIsLeftOut() = runTest {
        badges.loadGlobal()
        assertTrue(badges.resolve(null, "unheard-of/1", userId = null).isEmpty())
    }

    @Test
    fun aProviderTheUserTurnedOffIsLeftOut() = runTest {
        badges.loadGlobal()
        badges.loadThirdParty()
        assertEquals(2, badges.resolve(null, "subscriber/0", userId = "42").size)

        badges.enabled = setOf(BadgeProvider.Twitch)
        assertEquals(listOf(BadgeProvider.Twitch), badges.resolve(null, "subscriber/0", userId = "42").map { it.provider })
    }

    @Test
    fun aListIsAskedForOnlyOnceItsBadgesAreSwitchedOn() = runTest {
        switchedOn = setOf(BadgeProvider.Twitch)
        badges.retryMissing()
        assertEquals(listOf(0, 0, 0, 0), listOf(others.chatterinoCalls, others.ffzCalls, chatter.supporterCalls, chatter.contributorCalls))

        switchedOn += BadgeProvider.Chatterino
        badges.retryMissing()
        assertEquals("a list that is switched off is not one that failed", 1, others.chatterinoCalls)
        assertEquals(listOf("Chatterino Fan"), badges.resolve(null, null, userId = "42").map { it.title })
        assertEquals(0, others.ffzCalls)
    }

    @Test
    fun aProviderSwitchedOnIsAskedAtOnceWhileAnotherIsDown() = runTest {
        switchedOn = setOf(BadgeProvider.Twitch, BadgeProvider.Ffz)
        others.ffzSupporters = null
        badges.retryMissing()

        switchedOn += BadgeProvider.Chatterino
        badges.loadSwitchedOn()
        assertEquals(listOf("Chatterino Fan"), badges.resolve(null, null, userId = "42").map { it.title })
    }

    // ---- kinds of badges ----------------------------------------------------------------------

    @Test
    fun everyVersionOfATwitchBadgeIsOneKind() = runTest {
        twitch.global = listOf(
            FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber"),
            FakeTwitchBadges.badgeSet("subscriber", "12", "1-Year Subscriber"),
        )
        badges.loadGlobal()

        val kinds = badges.resolve(null, "subscriber/0", userId = null) + badges.resolve(null, "subscriber/12", userId = null)
        assertEquals(setOf("Twitch/subscriber"), kinds.map { it.kind }.toSet())
    }

    @Test
    fun theSameNameFromAnotherProviderIsAnotherKind() {
        assertTrue(Badge.kindOf(BadgeProvider.Twitch, "subscriber") != Badge.kindOf(BadgeProvider.SevenTv, "subscriber"))
    }

    @Test
    fun everyLoadedKindIsKnownOnce() = runTest {
        twitch.global = listOf(
            FakeTwitchBadges.badgeSet("subscriber", "12", "1-Year Subscriber"),
            FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber"),
            FakeTwitchBadges.badgeSet("bits", "100", "cheer 100"),
        )
        badges.loadGlobal()
        badges.loadChannel("22484632")
        badges.loadThirdParty()
        badges.sevenTvBadge("cosmetic-1", name = "Subscriber", tooltip = "7TV Subscriber")

        val known = badges.knownKinds()
        assertEquals(
            setOf("Twitch/subscriber", "Twitch/bits", "Chatterino/Chatterino Fan", "Ffz/supporter", "Chatter/supporter", "Chatter/contributor", "SevenTv/cosmetic-1"),
            known.map { it.kind }.toSet(),
        )
        assertEquals("the first version stands for the set", "Subscriber", known.first { it.kind == "Twitch/subscriber" }.title)
    }

    // ---- lists that did not answer --------------------------------------------------------------

    @Test
    fun theGlobalBadgesAreTriedAgainUntilTheyAreThere() = runTest {
        twitch.global = null
        badges.loadGlobal()
        assertTrue("without them no message has any badge", badges.resolve(null, "subscriber/0", userId = null).isEmpty())

        twitch.global = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber"))
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals(listOf("Subscriber"), badges.resolve(null, "subscriber/0", userId = null).map { it.title })

        val calls = twitch.globalCalls
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals("once they are in, they are not asked for again", calls, twitch.globalCalls)
    }

    @Test
    fun aListThatAnsweredIsNotThrownAwayWhenAnotherIsRetried() = runTest {
        others.chatterino = null
        badges.loadThirdParty()
        assertEquals(listOf("Supporter"), badges.resolve(null, null, userId = "7").map { it.title })

        others.chatterino = listOf("42")
        clock += 6 * 60_000L
        badges.retryMissing()

        assertEquals("the one that answered is still here", listOf("Supporter"), badges.resolve(null, null, userId = "7").map { it.title })
        assertEquals(listOf("Chatterino Fan"), badges.resolve(null, null, userId = "42").map { it.title })
        assertEquals("and was not asked twice", 1, chatter.supporterCalls)
    }

    @Test
    fun aChannelWhoseBadgesFailedIsTriedAgain() = runTest {
        twitch.channel = null
        badges.loadChannel("22484632")
        val afterFirst = twitch.channelCalls

        twitch.channel = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber of this channel"))
        clock += 6 * 60_000L
        badges.retryMissing()
        assertTrue(twitch.channelCalls > afterFirst)
        assertEquals(
            listOf("Subscriber of this channel"),
            badges.resolve("22484632", "subscriber/0", userId = null).map { it.title },
        )

        val calls = twitch.channelCalls
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals("a channel that answered is left alone", calls, twitch.channelCalls)
    }

    @Test
    fun aProviderThatIsDownIsNotAskedAgainStraightAway() = runTest {
        twitch.global = null
        badges.retryMissing()
        val calls = twitch.globalCalls

        clock += 60_000L
        badges.retryMissing()
        assertEquals("coming back to the app every minute must not mean asking every minute", calls, twitch.globalCalls)

        clock += 5 * 60_000L
        badges.retryMissing()
        assertTrue(twitch.globalCalls > calls)
    }

    @Test
    fun aGuestWhoLogsInGetsTwitchsBadgesRightAway() = runTest {
        twitch.loggedIn = false
        // Down for real, which must not make Twitch wait.
        others.chatterino = null
        badges.loadChannel("22484632")
        badges.retryMissing()
        val chatterinoCalls = others.chatterinoCalls

        twitch.loggedIn = true
        clock += 10_000L
        badges.retryMissing()

        assertEquals(listOf("Subscriber"), badges.resolve(null, "subscriber/0", userId = null).map { it.title })
        assertEquals(listOf("Subscriber of this channel"), badges.resolve("22484632", "subscriber/0", userId = null).map { it.title })
        assertEquals("a login does not bring Chatterino back", chatterinoCalls, others.chatterinoCalls)
    }

    @Test
    fun whatFailedWithoutANetworkIsLoadedOnceItIsBack() = runTest {
        online = false
        twitch.global = null
        twitch.channel = null
        others.chatterino = null
        badges.loadChannel("22484632")
        badges.retryMissing()

        online = true
        twitch.global = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber"))
        twitch.channel = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber of this channel"))
        others.chatterino = listOf("42")
        clock += 10_000L
        badges.retryMissing()

        assertEquals(listOf("Subscriber", "Chatterino Fan"), badges.resolve(null, "subscriber/0", userId = "42").map { it.title })
        assertEquals(listOf("Subscriber of this channel"), badges.resolve("22484632", "subscriber/0", userId = null).map { it.title })
    }

    @Test
    fun aTryTheNetworkCameBackDuringDoesNotCount() = runTest {
        online = false
        twitch.global = null
        twitch.globalGate = CompletableDeferred()
        launch { badges.retryMissing() }
        runCurrent()

        online = true
        twitch.globalGate?.complete(Unit)
        runCurrent()
        twitch.global = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "Subscriber"))
        badges.retryMissing()

        assertEquals(listOf("Subscriber"), badges.resolve(null, "subscriber/0", userId = null).map { it.title })
    }

    @Test
    fun theLoginAndTheConnectionRightAfterItAskOnlyOnce() = runTest {
        twitch.globalGate = CompletableDeferred()
        launch { badges.retryMissing() }
        launch { badges.retryMissing() }
        runCurrent()
        twitch.globalGate?.complete(Unit)
        runCurrent()

        assertEquals(1, twitch.globalCalls)
        assertEquals(1, others.chatterinoCalls)
    }

    // ---- who supports Chatter ----------------------------------------------------------------------

    @Test
    fun aSupporterWearsTheBadgeTheApiServes() = runTest {
        badges.loadThirdParty()

        val shown = badges.resolve(null, null, userId = "7").single()
        assertEquals("Supporter", shown.title)
        assertEquals(BadgeProvider.Chatter, shown.provider)
        assertEquals("the size Twitch's badges are loaded in", "https://api.lesh.me/badges/chatter/dark/2x.png", shown.url)
        assertEquals("https://api.lesh.me/badges/chatter/light/2x.png", shown.urlOnLight)
    }

    @Test
    fun anApiThatIsDownIsNamedAndTriedAgain() = runTest {
        val said = mutableListOf<String>()
        val watching = launch { trouble.unreachable.collect { said += it } }
        runCurrent()

        chatter.supporters = null
        badges.loadThirdParty()
        runCurrent()
        assertEquals(listOf(ServiceTrouble.CHATTER_API), said)

        chatter.supporters = listOf("7")
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals(1, badges.resolve(null, null, userId = "7").size)
        watching.cancel()
    }

    @Test
    fun withoutTheBadgePictureNobodyWearsIt() = runTest {
        // A badge without a picture would be an empty gap in every line of the supporter.
        chatter.badges = emptyList()
        badges.loadThirdParty()
        assertTrue(badges.resolve(null, null, userId = "7").isEmpty())

        chatter.badges = listOf(ChatterBadge(id = "chatter", images = mapOf("light" to mapOf("4x" to "/badges/chatter/light/4x.png"))))
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals(
            "any size and theme will do",
            "https://api.lesh.me/badges/chatter/light/4x.png",
            badges.resolve(null, null, userId = "7").single().url,
        )
    }

    // ---- who helped build Chatter -------------------------------------------------------------------

    @Test
    fun aContributorWearsTheContributorBadge() = runTest {
        badges.loadThirdParty()

        val shown = badges.resolve(null, null, userId = "8").single()
        assertEquals("Contributor", shown.title)
        assertEquals(BadgeProvider.Chatter, shown.provider)
        assertEquals("contributor", shown.set)
        assertEquals("https://api.lesh.me/badges/contributor/dark/2x.png", shown.url)
        assertEquals("https://api.lesh.me/badges/contributor/light/2x.png", shown.urlOnLight)
    }

    @Test
    fun aContributorWhoAlsoSupportsWearsBothContributorFirst() = runTest {
        chatter.contributors = listOf("7")
        badges.loadThirdParty()
        assertEquals(listOf("Contributor", "Supporter"), badges.resolve(null, null, userId = "7").map { it.title })
    }

    @Test
    fun theBadgePicturesAreAskedForOnceForBothLists() = runTest {
        badges.loadThirdParty()
        assertEquals(1, chatter.badgeCalls)
    }

    @Test
    fun aContributorListThatFailsLeavesTheSupportersAndIsTriedAgain() = runTest {
        val said = mutableListOf<String>()
        val watching = launch { trouble.unreachable.collect { said += it } }
        runCurrent()

        chatter.contributors = null
        badges.loadThirdParty()
        assertEquals(listOf("Supporter"), badges.resolve(null, null, userId = "7").map { it.title })

        clock += 6 * 60_000L
        badges.retryMissing()
        runCurrent()
        assertEquals("one note, not one per retry", listOf(ServiceTrouble.CHATTER_API), said)

        chatter.contributors = listOf("8")
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals(listOf("Contributor"), badges.resolve(null, null, userId = "8").map { it.title })
        assertEquals("the supporters were not asked again", 1, chatter.supporterCalls)
        watching.cancel()
    }

    @Test
    fun anEmptyIdIsLeftOut() = runTest {
        chatter.supporters = listOf("", "7")
        badges.loadThirdParty()
        assertEquals(1, badges.resolve(null, null, userId = "7").size)
        assertTrue(badges.resolve(null, null, userId = "").isEmpty())
    }

    // ---- FFZ's list ------------------------------------------------------------------------------------

    @Test
    fun anFfzBadgeIsFoundForEveryoneOnItsList() = runTest {
        badges.loadThirdParty()

        listOf("900", "77", "300").forEach { id ->
            val shown = badges.resolve(null, null, userId = id).single()
            assertEquals("FFZ Supporter", shown.title)
            assertEquals(BadgeProvider.Ffz, shown.provider)
            assertEquals("https://cdn.frankerfacez.com/badge/3/2", shown.url)
        }
        assertTrue(badges.resolve(null, null, userId = "78").isEmpty())
        assertTrue("not a Twitch id", badges.resolve(null, null, userId = "abc").isEmpty())
    }

    @Test
    fun anFfzBadgeKeepsItsColourBehindThePicture() = runTest {
        badges.loadThirdParty()
        assertEquals(0xFF755000.toInt(), badges.resolve(null, null, userId = "77").single().background)
    }

    @Test
    fun anFfzBadgeFromAnotherHostIsLeftOut() = runTest {
        badges.loadThirdParty()
        assertEquals(listOf("supporter"), badges.resolve(null, null, userId = "77").map { it.set })
    }

    @Test
    fun ffzBadgesGoWhenTurnedOff() = runTest {
        badges.loadThirdParty()
        badges.enabled = BadgeProvider.entries.toSet() - BadgeProvider.Ffz
        assertTrue(badges.resolve(null, null, userId = "77").isEmpty())
    }

    @Test
    fun ffzThatIsDownIsNamedAndTriedAgain() = runTest {
        val said = mutableListOf<String>()
        val watching = launch { trouble.unreachable.collect { said += it } }
        runCurrent()

        others.ffzSupporters = null
        badges.loadThirdParty()
        runCurrent()
        assertEquals(listOf(ServiceTrouble.FFZ), said)

        others.ffzSupporters = longArrayOf(77)
        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals(1, badges.resolve(null, null, userId = "77").size)

        clock += 6 * 60_000L
        badges.retryMissing()
        assertEquals("once it answered, it is not asked again", 2, others.ffzCalls)
        watching.cancel()
    }

    @Test
    fun onlyAPlainHexColourIsAColour() {
        assertEquals(0xFFFAAF19.toInt(), cssColor("#FAAF19"))
        assertEquals(0xFF595959.toInt(), cssColor("595959"))
        assertEquals(null, cssColor("red"))
        assertEquals(null, cssColor("#FFF"))
        assertEquals(null, cssColor(null))
    }

    // ---- what 7TV pushes over the socket ---------------------------------------------------------

    @Test
    fun aSevenTvBadgeShowsUpOnceItIsKnownAndWorn() = runTest {
        badges.sevenTvWearer("42", "cosmetic-1", worn = true)
        assertTrue("the badge itself has not been described yet", badges.resolve(null, null, userId = "42").isEmpty())

        badges.sevenTvBadge("cosmetic-1", name = "Subscriber", tooltip = "7TV Subscriber (1 Year)")
        val shown = badges.resolve(null, null, userId = "42")
        assertEquals(listOf("7TV Subscriber (1 Year)"), shown.map { it.title })
        assertEquals(listOf(BadgeProvider.SevenTv), shown.map { it.provider })
        assertEquals("https://cdn.7tv.app/badge/cosmetic-1/2x.webp", shown.single().url)
    }

    @Test
    fun takingASevenTvBadgeOffTakesItOffTheMessagesToo() = runTest {
        badges.sevenTvBadge("cosmetic-1", name = "Subscriber", tooltip = "7TV Subscriber")
        badges.sevenTvWearer("42", "cosmetic-1", worn = true)
        assertEquals(1, badges.resolve(null, null, userId = "42").size)

        badges.sevenTvWearer("42", "cosmetic-1", worn = false)
        assertTrue(badges.resolve(null, null, userId = "42").isEmpty())
    }

    @Test
    fun losingOneBadgeDoesNotTakeTheNewOneWithIt() = runTest {
        badges.sevenTvBadge("old", name = "Old", tooltip = "Old")
        badges.sevenTvBadge("new", name = "New", tooltip = "New")
        badges.sevenTvWearer("42", "old", worn = true)
        badges.sevenTvWearer("42", "new", worn = true)

        // 7TV removes the old entitlement after granting the new one.
        badges.sevenTvWearer("42", "old", worn = false)
        assertEquals(listOf("New"), badges.resolve(null, null, userId = "42").map { it.title })
    }

    // ---- 7TV badges and paints between starts ---------------------------------------------------

    private val paint = NamePaint(
        "paint",
        NamePaint.Kind.Linear,
        stops = listOf(NamePaint.Stop(0f, 0xFFE0B310.toInt()), NamePaint.Stop(1f, 0xFF787878.toInt())),
        angle = 135f,
        repeat = true,
        shadows = listOf(NamePaint.Shadow(0f, 1f, 0.1f, 0xFF000000.toInt())),
    )

    private fun keptFile() = SevenTvCosmeticsFile(folder.root.resolve("cache/names.json.gz"))

    /** The repository as a start of the app makes it, with what the last one kept. */
    private fun started() = BadgeRepository(
        twitch,
        others,
        chatter,
        { "Supporter" },
        { "Contributor" },
        trouble,
        cosmeticsFile = keptFile(),
    ) { clock }.also { it.restoreCosmetics() }

    private fun BadgeRepository.hearOf(userId: String) {
        sevenTvBadge("badge", name = "Subscriber", tooltip = "7TV Subscriber")
        sevenTvWearer(userId, "badge", worn = true)
        sevenTvPaint(paint)
        sevenTvPaintWearer(userId, "paint", worn = true)
    }

    @Test
    fun sevenTvBadgesAndPaintsAreThereOnTheNextStart() {
        started().apply { hearOf("42") }.keepCosmetics()

        val next = started()
        assertEquals(paint, next.paint("42"))
        assertEquals("https://cdn.7tv.app/badge/badge/2x.webp", next.sevenTvBadgeOf("42")?.url)
        assertEquals("7TV Subscriber", next.sevenTvBadgeOf("42")?.title)
        assertEquals("messages already there are told", 1L, next.revision(null))
    }

    @Test
    fun paintsSwitchedOffLeaveThePhoneAndTheBadgesStay() {
        val badges = started().apply { hearOf("42") }
        badges.keepCosmetics()

        badges.rememberPaints(false)
        // Still on its way.
        badges.hearOf("43")
        badges.keepCosmetics()

        assertNull(badges.paint("42"))
        assertNull(badges.paint("43"))
        assertEquals(emptyList<WornCosmetic>(), keptFile().read()!!.paintWearers)
        assertEquals("7TV Subscriber", started().sevenTvBadgeOf("42")?.title)
    }

    @Test
    fun badgesSwitchedOffAreNotHeardOfAnyMore() {
        val badges = started().apply { hearOf("42") }
        badges.rememberSevenTv(false)
        badges.hearOf("43")
        assertNull(badges.sevenTvBadgeOf("42"))
        assertNull(badges.sevenTvBadgeOf("43"))

        badges.rememberSevenTv(true)
        badges.hearOf("43")
        assertEquals("7TV Subscriber", badges.sevenTvBadgeOf("43")?.title)
    }

    @Test
    fun aMessageBuiltBeforeTheRestoreWaitsForIt() = runTest {
        started().apply { hearOf("42") }.keepCosmetics()
        val next = BadgeRepository(
            twitch,
            others,
            chatter,
            { "Supporter" },
            { "Contributor" },
            trouble,
            cosmeticsFile = keptFile(),
        ) { clock }
        next.loadGlobal()
        assertFalse(next.complete(null))
        val body = MessageBody.from(object : MessageBody.Source {
            val revision = next.revision(null)
            override fun segments() = emptyList<Segment>()
            override fun badges() = next.resolve(null, null, "42")
            override fun paint() = next.paint("42")
            override fun worthKeeping() = !next.complete(null)
            override fun hasChanges() = revision != next.revision(null)
        })
        assertNull(body.paint)

        next.restoreCosmetics()
        assertTrue(next.complete(null))
        val rebuilt = body.rebuilt()
        assertEquals(paint, rebuilt.paint)
        assertEquals(listOf("7TV Subscriber"), rebuilt.badges.map { it.title })
    }

    @Test
    fun whatSevenTvToldAWeekAgoIsForgotten() {
        started().apply { hearOf("42") }.keepCosmetics()
        clock += 6L * 24 * 60 * 60_000
        started().apply {
            assertEquals(paint, paint("42"))
            // Reading it is not hearing of it again, and neither is writing the file for someone else.
            hearOf("43")
        }.keepCosmetics()
        clock += 1L * 24 * 60 * 60_000
        started().apply {
            assertNull(paint("42"))
            assertNull(sevenTvBadgeOf("42"))
            assertEquals(paint, paint("43"))
        }
        assertEquals("off the phone too", listOf("43"), keptFile().read()!!.paintWearers.map { it.userId })
    }

    @Test
    fun aWeekCountsWhileChatterKeepsRunningToo() {
        val badges = started().apply { hearOf("42") }
        badges.keepCosmetics()
        clock += 7L * 24 * 60 * 60_000
        assertNull(badges.paint("42"))
        assertNull(badges.sevenTvBadgeOf("42"))

        badges.keepCosmetics()
        assertEquals("leaving the app is enough to get it off the phone", emptyList<WornCosmetic>(), keptFile().read()!!.paintWearers)
    }

    @Test
    fun aHalfWrittenFileGoesWithTheRest() {
        val half = folder.root.resolve("cache/names.json.gz.part")
        val badges = started().apply { hearOf("42") }
        badges.keepCosmetics()
        half.writeText("cut short")
        badges.forgetCosmetics()
        assertFalse(half.exists())

        half.writeText("cut short")
        started()
        assertFalse(half.exists())
    }

    @Test
    fun somethingTakenOffStaysOffOnTheNextStart() {
        started().apply { hearOf("42") }.keepCosmetics()
        started().apply { sevenTvPaintWearer("42", "paint", worn = false) }.keepCosmetics()
        started().apply {
            assertNull(paint("42"))
            assertEquals("7TV Subscriber", sevenTvBadgeOf("42")?.title)
        }
    }

    @Test
    fun forgettingTakesWearersOffThePhoneButStillKnowsTheirPaints() {
        val badges = started().apply { hearOf("42") }
        badges.keepCosmetics()
        badges.forgetCosmetics()
        assertNull(badges.paint("42"))
        assertEquals(0L, badges.keptCosmeticsSize())
        badges.keepCosmetics()
        assertEquals("nothing new to keep", 0L, badges.keptCosmeticsSize())

        // 7TV describes a paint once per connection, so only its wearer comes again.
        badges.sevenTvPaintWearer("42", "paint", worn = true)
        assertEquals(paint, badges.paint("42"))
    }

    @Test
    fun nothingIsKeptWhileSevenTvBadgesAreOff() {
        val badges = started().apply { hearOf("42") }
        badges.enabled = setOf(BadgeProvider.Twitch)
        badges.keepCosmetics()
        assertEquals(0L, badges.keptCosmeticsSize())
    }

    @Test
    fun aBrokenFileIsLikeNone() {
        started().apply { hearOf("42") }.keepCosmetics()
        folder.root.resolve("cache/names.json.gz").writeText("no gzip")
        assertNull(started().paint("42"))
    }

    @Test
    fun theFileStaysSmall() {
        // As hard to compress as can be: everyone wears something of their own, with random colors.
        val random = Random(7)
        fun id() = String(CharArray(26) { "0123456789ABCDEFGHJKMNPQRSTVWXYZ"[random.nextInt(32)] })
        fun paintOf(id: String) = paint.copy(
            id = id,
            angle = random.nextInt(360).toFloat(),
            stops = List(6) { NamePaint.Stop(random.nextInt(100) / 100f, random.nextInt()) },
            shadows = List(2) { NamePaint.Shadow(random.nextInt(4).toFloat(), random.nextInt(4).toFloat(), random.nextInt(50) / 10f, random.nextInt()) },
        )
        val badges = started()
        val painted = List(3_000) { random.nextInt(100_000_000, 1_500_000_000).toString() }
        painted.forEach { userId ->
            clock += random.nextLong(60_000)
            val paintId = id().also { badges.sevenTvPaint(paintOf(it)) }
            badges.sevenTvPaintWearer(userId, paintId, worn = true)
            val badgeId = id().also { badges.sevenTvBadge(it, name = "Badge", tooltip = "7TV Subscriber - ${random.nextInt(60)} Months") }
            badges.sevenTvWearer("9$userId", badgeId, worn = true)
        }
        badges.keepCosmetics()
        val next = started()
        assertNull("only the thousand seen last", next.paint(painted[1_999]))
        assertEquals(badges.paint(painted[2_000]), next.paint(painted[2_000]))
        assertTrue("${next.keptCosmeticsSize()} bytes", next.keptCosmeticsSize() < 300_000)
    }

    @Test
    fun removingAChannelDropsOnlyItsBadges() = runTest {
        badges.loadGlobal()
        badges.loadChannel("a")
        badges.loadChannel("b")
        badges.removeChannel("a")
        assertEquals("Subscriber", badges.resolve("a", "subscriber/0", null).single().title)
        assertEquals("Subscriber of this channel", badges.resolve("b", "subscriber/0", null).single().title)
        assertTrue(!badges.complete("a"))
        badges.loadChannel("a")
        assertEquals("Subscriber of this channel", badges.resolve("a", "subscriber/0", null).single().title)
    }

    @Test
    fun aBadgeAnswerAfterRemovalCannotRestoreTheChannel() = runTest {
        val gate = CompletableDeferred<Unit>()
        twitch.channelGate = gate
        val pending = launch { badges.loadChannel("a") }
        runCurrent()
        badges.removeChannel("a")
        gate.complete(Unit)
        pending.join()
        assertTrue(badges.resolve("a", "subscriber/0", null).isEmpty())
        assertTrue(!badges.complete("a"))
        assertTrue(badges.arrived.value.isEmpty())
    }

    @Test
    fun removedFailedBadgesAreNotRetried() = runTest {
        badges.loadGlobal()
        badges.loadThirdParty()
        twitch.channel = null
        badges.loadChannel("a")
        badges.removeChannel("a")
        badges.retryMissing()
        assertEquals(1, twitch.channelCalls)
    }

    @Test
    fun cosmeticDefinitionsStayBoundedWithoutLosingCurrentWearers() {
        badges.sevenTvBadge("worn", "Worn", "Worn")
        badges.sevenTvWearer("42", "worn", worn = true)
        val paint = NamePaint("worn", NamePaint.Kind.Linear, emptyList())
        badges.sevenTvPaint(paint)
        badges.sevenTvPaintWearer("42", "worn", worn = true)
        repeat(6_000) { index ->
            badges.sevenTvBadge("badge-$index", "Badge", "Badge")
            badges.sevenTvPaint(paint.copy(id = "paint-$index"))
        }
        assertTrue(badges.knownKinds().size <= 5_512)
        assertEquals("worn", badges.resolve(null, null, "42").single().set)
        assertEquals(paint, badges.paint("42"))
        badges.sevenTvWearer("43", "badge-5999", worn = true)
        badges.sevenTvPaintWearer("43", "paint-5999", worn = true)
        assertEquals("badge-5999", badges.resolve(null, null, "43").single().set)
        assertEquals("paint-5999", badges.paint("43")?.id)
    }

    // ---- Twitch's lists of the last start -----------------------------------------------------

    private val twitchFiles by lazy { TwitchBadgeFiles(folder.root.resolve("twitch-badges")) }

    private fun nextStart() = BadgeRepository(
        twitch,
        others,
        chatter,
        { "Supporter" },
        { "Contributor" },
        trouble,
        twitchFiles = twitchFiles,
        online = { online },
    ) { clock }

    private fun BadgeRepository.titles(channelId: String?, tag: String = "subscriber/0") = resolve(channelId, tag, userId = null).map { it.title }

    @Test
    fun theNextStartHasTwitchsBadgesWithoutAskingTwitch() = runTest {
        nextStart().run {
            loadGlobal()
            loadChannel("22484632")
        }
        val (globalCalls, channelCalls) = twitch.globalCalls to twitch.channelCalls

        clock += 60 * 60_000L
        val later = nextStart()
        assertTrue(later.loadGlobal())
        later.loadChannel("22484632")

        assertEquals(listOf("Subscriber"), later.titles(null))
        assertEquals(listOf("Subscriber of this channel"), later.titles("22484632"))
        assertEquals("the global list is not asked for", globalCalls, twitch.globalCalls)
        assertEquals("nor the channel's", channelCalls, twitch.channelCalls)
        assertTrue("messages built now stay as they are", later.complete("22484632"))
    }

    @Test
    fun keptBadgesShowWhileAnOldListIsAskedForAgain() = runTest {
        nextStart().run {
            loadGlobal()
            loadChannel("22484632")
        }
        clock += 13 * 60 * 60_000L
        twitch.channel = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "New subscriber badge"))
        twitch.channelGate = CompletableDeferred()
        val later = nextStart()

        val load = launch { later.loadChannel("22484632") }
        runCurrent()
        assertEquals("kept until Twitch answers", listOf("Subscriber of this channel"), later.titles("22484632"))
        assertFalse("but not final yet", later.complete("22484632"))

        twitch.channelGate!!.complete(Unit)
        load.join()
        assertEquals(listOf("New subscriber badge"), later.titles("22484632"))
        assertEquals("and kept for the start after", listOf("New subscriber badge"), twitchFiles.read("22484632")!!.badges.values.map { it.title })
    }

    @Test
    fun keptBadgesStayWhenTwitchDoesNotAnswer() = runTest {
        nextStart().run {
            loadGlobal()
            loadChannel("22484632")
        }
        clock += 13 * 60 * 60_000L
        twitch.global = null
        twitch.channel = null
        val later = nextStart()

        assertFalse(later.loadGlobal())
        later.loadChannel("22484632")
        assertEquals(listOf("Subscriber"), later.titles(null))
        assertEquals(listOf("Subscriber of this channel"), later.titles("22484632"))
    }

    @Test
    fun aGuestGetsTheKeptBadgesThoughTwitchWillNotTellThem() = runTest {
        nextStart().run {
            loadGlobal()
            loadChannel("22484632")
        }
        twitch.loggedIn = false
        clock += 13 * 60 * 60_000L
        val guest = nextStart()

        assertTrue("not asked is not unanswered", guest.loadGlobal())
        guest.loadChannel("22484632")
        assertEquals(listOf("Subscriber of this channel"), guest.titles("22484632"))
        assertTrue(guest.complete("22484632"))
    }

    @Test
    fun withoutKeptBadgesTwitchIsAskedAsBefore() = runTest {
        val fresh = nextStart()
        fresh.loadGlobal()
        fresh.loadChannel("22484632")
        assertEquals(1, twitch.globalCalls)
        assertEquals(1, twitch.channelCalls)
        assertTrue(fresh.complete("22484632"))
    }

    @Test
    fun aListGrownOldWhileTheAppRanIsAskedForOnReturn() = runTest {
        val running = nextStart()
        running.loadGlobal()
        running.loadChannel("22484632")
        running.retryMissing()
        assertEquals("fresh lists are left alone", 1 to 1, twitch.globalCalls to twitch.channelCalls)

        clock += 13 * 60 * 60_000L
        twitch.global = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "Renamed"))
        running.retryMissing()
        assertEquals(2 to 2, twitch.globalCalls to twitch.channelCalls)
        assertEquals(listOf("Renamed"), running.titles(null))
    }

    @Test
    fun aReloadByHandAsksTwitchHoweverFresh() = runTest {
        nextStart().run {
            loadGlobal()
            loadChannel("22484632")
        }
        twitch.channel = listOf(FakeTwitchBadges.badgeSet("subscriber", "0", "New subscriber badge"))
        val later = nextStart()
        later.loadGlobal()
        later.loadChannel("22484632")
        assertEquals(1 to 1, twitch.globalCalls to twitch.channelCalls)

        later.reloadTwitch(listOf("22484632"))
        assertEquals(2 to 2, twitch.globalCalls to twitch.channelCalls)
        assertEquals(listOf("New subscriber badge"), later.titles("22484632"))
    }

    @Test
    fun aRemovedChannelTakesItsKeptBadgesAlong() = runTest {
        val running = nextStart()
        running.loadGlobal()
        running.loadChannel("22484632")
        assertTrue(twitchFiles.read("22484632") != null)

        running.removeChannel("22484632")
        assertNull(twitchFiles.read("22484632"))
        assertTrue("the global list stays", twitchFiles.read(TwitchBadgeFiles.GLOBAL) != null)
    }

    @Test
    fun aChannelRemovedWhileTwitchAnswersLeavesNoFile() = runTest {
        val running = nextStart()
        twitch.channelGate = CompletableDeferred()
        val load = launch { running.loadChannel("22484632") }
        runCurrent()
        running.removeChannel("22484632")
        twitch.channelGate!!.complete(Unit)
        load.join()
        assertNull(twitchFiles.read("22484632"))
    }
}
