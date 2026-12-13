package app.plait.broker.server;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BinderNamesTest {
    static class Stub {
        private static final int TRANSACTION_example = 7;
        private static final long TRANSACTION_wrongType = 8;
        private final int TRANSACTION_instance = 9;
        private static final int UNRELATED = 10;
    }

    @Test
    public void migratesLegacyKeysUsingStaticIntegerTransactionFields() {
        String descriptor = BinderNamesTest.class.getName();
        String key = descriptor + ".example";
        assertEquals(key, BinderNames.key(descriptor, 7));
        assertEquals(key, BinderNames.migrate(descriptor + "#7"));
        assertEquals(key, BinderNames.migrate(key));

        for (int code : new int[]{8, 9, 10}) {
            assertEquals(descriptor + "#" + code, BinderNames.migrate(descriptor + "#" + code));
        }
    }

    @Test
    public void preservesUnknownDescriptorsAndUnparseableLegacyKeys() {
        for (String key : new String[]{"", "#7", "missing.interface#7", "missing.interface#",
                "missing.interface#2147483648", "missing.interface#abc"}) {
            assertEquals(key, BinderNames.migrate(key));
        }
    }
}
