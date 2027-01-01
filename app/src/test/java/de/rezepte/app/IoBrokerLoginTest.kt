package de.rezepte.app

import org.junit.Assert.assertEquals
import org.junit.Test

class IoBrokerLoginTest {
    private var time = 1_000L
    private val gate = IoBrokerLoginGate { time }
    private val minute = 60_000L

    @Test fun withoutRefusalConnectsAtOnce() = assertEquals(0L, gate.remaining())

    @Test fun wrongPasswordIsRepeatedRarely() {
        gate.refused(withLogin = true)
        assertEquals(10 * minute, gate.remaining())
        time += 10 * minute
        assertEquals(0L, gate.remaining())
        gate.refused(withLogin = true)
        assertEquals(65 * minute, gate.remaining())
    }

    @Test fun parallelRefusalsCountOnce() {
        gate.refused(withLogin = true)
        gate.refused(withLogin = true)
        assertEquals(10 * minute, gate.remaining())
    }

    @Test fun missingLoginWaitsFiveMinutes() {
        gate.refused(withLogin = false)
        assertEquals(5 * minute, gate.remaining())
    }

    @Test fun newCredentialsMayTryAtOnce() {
        gate.refused(withLogin = true)
        gate.reset()
        assertEquals(0L, gate.remaining())
        gate.refused(withLogin = true)
        assertEquals(10 * minute, gate.remaining())
    }

    @Test fun specialCharactersAreEncoded() =
        assertEquals("&user=Apropo&pass=ge+heim%26%2B%C3%A4%25%3D", ioBrokerLoginQuery("Apropo", "ge heim&+ä%="))
}
