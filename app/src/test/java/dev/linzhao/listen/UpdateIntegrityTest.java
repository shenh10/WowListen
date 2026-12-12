package dev.linzhao.listen;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.fail;

public class UpdateIntegrityTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test public void validDownloadedFilePasses() throws Exception {
        File file = temporary.newFile();
        Files.write(file.toPath(), "abc".getBytes(StandardCharsets.UTF_8));
        UpdateIntegrity.verify(file, 3, ABC);
    }

    @Test public void rejectsSameLengthTampering() throws Exception {
        File file = temporary.newFile();
        Files.write(file.toPath(), "abd".getBytes(StandardCharsets.UTF_8));
        reject(file, 3);
    }

    @Test public void rejectsTruncatedDownload() throws Exception {
        File file = temporary.newFile();
        Files.write(file.toPath(), "ab".getBytes(StandardCharsets.UTF_8));
        reject(file, 3);
    }

    @Test public void rejectsMissingFile() throws Exception {
        reject(new File(temporary.getRoot(), "missing.apk"), 3);
    }

    private void reject(File file, long size) throws Exception {
        try { UpdateIntegrity.verify(file, size, ABC); fail("Corrupt download accepted"); }
        catch (IOException expected) { }
    }
}
