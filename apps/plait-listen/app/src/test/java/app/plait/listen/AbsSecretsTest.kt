package app.plait.listen

import java.io.File
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AbsSecretsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun encryptsEachSecretWithItsOwnKeyAndExactServerBindingThenWipesOnSignOut() {
        val keys = mutableMapOf<String, SecretKey>()
        val source = AbsKeySource { alias -> keys.getOrPut(alias) { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() } }
        val folder = temp.newFolder()
        val secrets = AbsSecretFiles(folder, source, File::readBytes, File::writeBytes, { it.delete() })
        val endpoint = "https://shelf.example:8443"
        for (type in listOf("password", "key", "tokens")) {
            secrets.write("server", type, endpoint, "fixture $type")
            assertEquals("fixture $type", secrets.read("server", type, endpoint))
            assertFalse(File(folder, "server.$type").readBytes().toString(Charsets.UTF_8).contains("fixture"))
        }
        assertEquals(3, keys.size)
        assertThrows(AEADBadTagException::class.java) { secrets.read("server", "password", "https://shelf.example:443") }
        secrets.write("server", "password", endpoint, null)
        assertNull(secrets.read("server", "password", endpoint))
        assertEquals("fixture tokens", secrets.read("server", "tokens", endpoint))
        secrets.wipe("server", endpoint)
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }
}
