package uk.wardy.shiftwake.update

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifyArchiveTest {
    private val installed = InstalledFacts("uk.wardy.shiftwake", 10000, setOf("AA11"))

    @Test
    fun verifyRejectsWrongPackageNotNewerWrongCertAndAcceptsGenuine() {
        assertEquals(VerifyResult.OK, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("AA11")), installed))
        assertEquals(VerifyResult.WRONG_PACKAGE, verifyArchive(ArchiveFacts("com.evil.app", 10001, setOf("AA11")), installed))
        assertEquals(VerifyResult.WRONG_PACKAGE, verifyArchive(ArchiveFacts(null, 10001, setOf("AA11")), installed))
        assertEquals(VerifyResult.NOT_NEWER, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 10000, setOf("AA11")), installed))
        assertEquals(VerifyResult.NOT_NEWER, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 9999, setOf("AA11")), installed))
        assertEquals(VerifyResult.WRONG_CERTIFICATE, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("BB22")), installed))
        assertEquals(VerifyResult.WRONG_CERTIFICATE, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 10001, emptySet()), installed))
        assertEquals(VerifyResult.WRONG_CERTIFICATE, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("AA11", "BB22")), installed))
    }

    @Test
    fun installedAppWithNoCertificateNeverVerifies() {
        val none = InstalledFacts("uk.wardy.shiftwake", 10000, emptySet())
        assertEquals(VerifyResult.WRONG_CERTIFICATE, verifyArchive(ArchiveFacts("uk.wardy.shiftwake", 10001, emptySet()), none))
    }
}
