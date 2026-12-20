package com.xyrospace.expensetracker.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.ui.lock.errorText
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppLockRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: AppLockRepository
    private var now = 1_000_000L

    @Before
    fun setUp() {
        dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(temporaryFolder.root, "lock.preferences_pb")
        }
        repository = AppLockRepository(dataStore) { now }
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun onlyTheRightPinIsAcceptedAndThePinIsNeverStored() = runBlocking {
        assertEquals(AppLockSettings(), repository.settings.first())
        repository.setPin("493827", useBiometrics = true, canRecover = true)

        assertEquals(AppLockSettings(true, true, true), repository.settings.first())
        assertEquals(PinCheck.Wrong(4), repository.check("493826"))
        assertEquals(PinCheck.Correct, repository.check("493827"))
        assertEquals(PinCheck.Wrong(4), repository.check(""))
        assertFalse(dataStore.data.first().asMap().values.any { "493827" in it.toString() })
    }

    @Test
    fun repeatedMistakesHaveToWaitLongerEachTimeEvenInANewProcess() = runBlocking {
        repository.setPin("1234", useBiometrics = false, canRecover = false)
        repeat(4) { assertEquals(PinCheck.Wrong(4 - it), repository.check("0000")) }
        assertEquals(PinCheck.Wait(30), repository.check("0000"))

        val restarted = AppLockRepository(dataStore) { now }
        now += 10_000
        assertEquals("the right PIN has to wait too", PinCheck.Wait(20), restarted.check("1234"))
        now += 20_000
        assertEquals(PinCheck.Wait(60), restarted.check("0000"))
        // Setting the clock back can't make the wait longer than it was.
        now = 0
        assertEquals(PinCheck.Wait(60), restarted.check("1234"))
        now = 2_000_000
        assertEquals(PinCheck.Correct, restarted.check("1234"))
        assertEquals(PinCheck.Wrong(4), restarted.check("0000"))
    }

    @Test
    fun changingAndTurningOffForgetTheOldPin() = runBlocking {
        repository.setPin("1234", useBiometrics = true, canRecover = true)
        repository.setPin("5678", useBiometrics = false, canRecover = true)
        assertTrue(repository.check("1234") is PinCheck.Wrong)
        assertEquals(PinCheck.Correct, repository.check("5678"))

        repository.turnOff()
        assertEquals(AppLockSettings(), repository.settings.first())
        assertTrue(dataStore.data.first().asMap().isEmpty())
        repository.setUseBiometrics(true)
        assertEquals(AppLockSettings(), repository.settings.first())
    }

    @Test
    fun pinsHaveFourToEightDigits() {
        assertEquals(
            listOf(false, true, true, false, false),
            listOf("123", "1234", "12345678", "123456789", "12a4").map(AppLockRepository::isValidPin),
        )
        assertEquals("Wrong PIN. 1 attempt left.", PinCheck.Wrong(1).errorText())
        assertEquals("Too many attempts. Try again in 30 seconds.", PinCheck.Wait(30).errorText())
        assertEquals("Too many attempts. Try again in 2 minutes.", PinCheck.Wait(61).errorText())
    }

    @Test
    fun theCurrencyIsKesUntilAnotherIsChosen() = runBlocking {
        val currencies = CurrencyRepository(dataStore)
        assertEquals("KES", currencies.currency.first())
        currencies.setCurrency("USD")
        assertEquals("USD", currencies.currency.first())
        assertTrue(runCatching { currencies.setCurrency("XXX") }.isFailure)
        CurrencyRepository.SUPPORTED.forEach { java.util.Currency.getInstance(it) }
    }
}
