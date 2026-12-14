package app.plait.broker.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class PolicyPruneTest {
    @Test public void prunesTargetsOnlyWhenMissingInTheEntryUser() {
        Policy.Entry personal = entry(10123);
        Policy.Entry work = entry(1010123);
        Policy.Cap presentOnlyInWork = cap("freeze com.example.work");
        Policy.Cap missingInWork = cap("freeze com.example.removed");
        Policy.Cap allowed = cap("freeze com.example.allowed");
        allowed.allowed = true;
        Policy.Cap used = cap("freeze com.example.used");
        used.uses = 1;
        personal.caps.add(cap("freeze com.example.work"));
        work.caps.addAll(List.of(presentOnlyInWork, missingInWork, allowed, used));

        assertTrue(Policy.pruneScopedEntries(List.of(personal, work),
                (userId, target) -> userId == 10 && target.equals("com.example.work")));

        assertTrue(personal.caps.isEmpty());
        assertEquals(List.of(presentOnlyInWork, allowed, used), work.caps);
    }

    private static Policy.Entry entry(int uid) {
        Policy.Entry entry = new Policy.Entry();
        entry.uid = uid;
        return entry;
    }

    private static Policy.Cap cap(String key) {
        Policy.Cap cap = new Policy.Cap();
        cap.key = key;
        cap.type = Policy.CAP_SCOPED;
        return cap;
    }
}
