package org.bbnors.api.lab;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ScriptStorageTest {

    private static Path tmp() throws IOException {
        return Files.createTempDirectory("bbnors-lab-test");
    }

    @Test
    public void createSaveLoadRoundTripAndPersistAcrossInstances() throws IOException {
        Path dir = tmp();
        ScriptStorage s = new ScriptStorage(dir);
        s.create("MyTest");
        assertTrue(s.load("MyTest").contains("class MyTest implements Script"));
        s.save("MyTest", "// edited\n");
        ScriptStorage again = new ScriptStorage(dir); // "after a RuneLite restart"
        assertEquals("// edited\n", again.load("MyTest"));
        assertEquals(List.of("MyTest"), again.list().stream().map(ScriptStorage.StoredScript::name).toList());
    }

    @Test
    public void createRefusesDuplicatesAndBadNames() throws IOException {
        ScriptStorage s = new ScriptStorage(tmp());
        s.create("A");
        for (String bad : new String[]{"A", "../evil", "", "1abc", "has space", "x".repeat(61)}) {
            try {
                s.create(bad);
                fail("accepted '" + bad + "'");
            } catch (IOException expected) {
                // ok
            }
        }
    }

    @Test
    public void renameMovesFileAndSelectedState() throws IOException {
        ScriptStorage s = new ScriptStorage(tmp());
        s.save("Old", "x");
        s.setState("selected", "Old");
        s.rename("Old", "New");
        assertFalse(s.exists("Old"));
        assertEquals("x", s.load("New"));
        assertEquals("New", s.state("selected", null));
    }

    @Test
    public void deleteMovesToTrashInsteadOfDestroying() throws IOException {
        Path dir = tmp();
        ScriptStorage s = new ScriptStorage(dir);
        s.save("Gone", "keep me");
        s.delete("Gone");
        assertFalse(s.exists("Gone"));
        try (var trash = Files.list(dir.resolve(".trash"))) {
            assertTrue(trash.anyMatch(p -> p.getFileName().toString().startsWith("Gone-")));
        }
    }

    @Test
    public void labStatePersists() throws IOException {
        Path dir = tmp();
        new ScriptStorage(dir).setState("fontSize", "14");
        assertEquals("14", new ScriptStorage(dir).state("fontSize", "12"));
        assertEquals("dflt", new ScriptStorage(dir).state("missing", "dflt"));
    }

    @Test
    public void examplesInstallOnceAndNeverOverwriteEdits() throws IOException {
        ScriptStorage s = new ScriptStorage(tmp());
        List<String> added = s.installExamples();
        assertTrue(added.containsAll(List.of("BankTest", "WalkTest", "InteractionTest", "InventoryTest", "ApiProbe")));
        s.save("BankTest", "// my edits");
        assertTrue(s.installExamples().isEmpty());
        assertEquals("// my edits", s.load("BankTest"));
    }
}
