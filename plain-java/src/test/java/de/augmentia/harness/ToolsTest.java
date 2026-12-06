package de.augmentia.harness;

import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolsTest {

    @Test
    void bashReturnsOutputAndExitCode() {
        Tools tools = new Tools();
        String result = tools.bash("echo hello");
        assertTrue(result.contains("exit=0"));
        assertTrue(result.contains("hello"));
    }

    @Test
    void readFileReturnsNumberedLines(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("test.txt");
        Files.writeString(file, "line1\nline2");
        Tools tools = new Tools();
        String content = tools.readFile(file.toString(), 0, 10);
        assertTrue(content.contains("1: line1"));
        assertTrue(content.contains("2: line2"));
    }

    @Test
    void readFileOffsetAndLimit(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("test.txt");
        Files.writeString(file, "a\nb\nc\nd");
        Tools tools = new Tools();
        String content = tools.readFile(file.toString(), 1, 2);
        assertTrue(content.contains("2: b"));
        assertTrue(content.contains("3: c"));
        assertTrue(!content.contains("1: a"));
    }

    @Test
    void writeFileCreatesParentDirectories(@TempDir Path tempDir) {
        Tools tools = new Tools();
        Path target = tempDir.resolve("nested/dir/file.txt");
        String result = tools.writeFile(target.toString(), "hello");
        assertTrue(result.startsWith("OK:"));
        assertTrue(Files.exists(target));
    }

    @Test
    void searchReplaceRequiresUniqueMatch(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("test.txt");
        Files.writeString(file, "aaa aaa");
        Tools tools = new Tools();
        String result = tools.searchReplace(file.toString(), "aaa", "bbb");
        assertTrue(result.startsWith("ERROR:"));
    }

    @Test
    void searchReplaceReplacesUniqueMatch(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("test.txt");
        Files.writeString(file, "hello world");
        Tools tools = new Tools();
        String result = tools.searchReplace(file.toString(), "world", "agent");
        assertTrue(result.startsWith("OK:"));
        assertEquals("hello agent", Files.readString(file));
    }

    @Test
    void schemasHasFourLocalTools() {
        Tools tools = new Tools();
        assertEquals(4, tools.schemas().size());
    }

    @Test
    void unknownToolReturnsError() {
        Tools tools = new Tools();
        String result = tools.dispatch("nonexistent", Map.of());
        assertTrue(result.startsWith("ERROR: unknown tool"));
    }

    @Test
    void truncateKeepsShortTextAndCutsLongText() {
        Tools tools = new Tools();
        assertEquals("short", tools.truncate("short"));
        String longText = "x".repeat(Tools.TRUNCATE_LIMIT + 100);
        String truncated = tools.truncate(longText);
        assertTrue(truncated.contains("truncated"));
        assertTrue(truncated.length() < longText.length());
    }

    @Test
    void dispatchConvertsNumericStrings() {
        Tools tools = new Tools();
        String result = tools.dispatch("read_file", Map.of("path", "/nonexistent", "offset", "0", "limit", "5"));
        assertTrue(result.startsWith("ERROR:"));
    }

    @Test
    void errorBranchesReturnObservations(@TempDir Path tempDir) {
        Tools tools = new Tools();
        assertTrue(tools.bash("").startsWith("ERROR: empty command"));
        assertTrue(tools.readFile(tempDir.resolve("missing.txt").toString(), 0, 10).startsWith("ERROR:"));
        assertEquals("", tools.truncate(null));

        Path file = tempDir.resolve("test.txt");
        tools.writeFile(file.toString(), "hello");
        assertTrue(tools.searchReplace(file.toString(), "not-there", "x").startsWith("ERROR:"));
        assertTrue(tools.searchReplace(file.toString(), "", "x").startsWith("ERROR:"));
    }
}
