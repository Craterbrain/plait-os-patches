package app.plait.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class ArchiveSignerTest {
    private val manifest = ArchiveCheck.manifest("com.example.app", 0, 42L, emptyMap()).toByteArray()
    private val keyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val key = Base64.getEncoder().encodeToString(keyPair.public.encoded)
    private val signature = Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run {
        initSign(keyPair.private)
        update(manifest)
        sign()
    })

    @Test
    fun verifiesExactManifestBytesWithWhitespaceAroundBase64() {
        assertTrue(ArchiveSigner.verify(manifest, "$signature\n", " $key\r\n"))
        assertFalse(ArchiveSigner.verify(manifest + '\n'.code.toByte(), signature, key))
    }

    @Test
    fun rejectsMalformedBase64AndDecodedGarbage() {
        for (invalid in listOf("", "!!!", "AQID")) {
            assertFalse(ArchiveSigner.verify(manifest, invalid, key))
            assertFalse(ArchiveSigner.verify(manifest, signature, invalid))
        }
    }
}
