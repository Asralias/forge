package forge.web.lab;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Ours, not Forge's. */
public class LabFoldersTest {
    // Fails if the app doesn't use the first listed folder that exists, or can't start without the file
    @Test
    public void theFirstFolderThatExistsIsUsed() throws IOException {
        final Path root = Files.createTempDirectory("folders");
        final Path app = Files.createDirectories(root.resolve("app"));
        final Path otherwise = root.resolve("otherwise");
        Assert.assertEquals(LabFolders.listed(app, "games", otherwise), otherwise.toAbsolutePath());
        Files.writeString(app.resolve(LabFolders.FILE), "games=../beside/games, games\n");
        Assert.assertEquals(LabFolders.listed(app, "games", otherwise), otherwise.toAbsolutePath());
        Files.createDirectories(app.resolve("games"));
        Assert.assertEquals(LabFolders.listed(app, "games", otherwise), app.resolve("games").toAbsolutePath());
        Files.createDirectories(root.resolve("beside/games"));
        Assert.assertEquals(LabFolders.listed(app, "games", otherwise), root.resolve("beside/games").toAbsolutePath());
        Assert.assertEquals(LabFolders.listed(app, "plans", otherwise), otherwise.toAbsolutePath());
    }
}
