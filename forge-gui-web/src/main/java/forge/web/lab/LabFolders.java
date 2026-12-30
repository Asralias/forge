package forge.web.lab;

import forge.localinstance.properties.ForgeConstants;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Ours, not Forge's. Where games are saved and plans are read, the same however the app is started. commander-lab.properties beside Forge's
 * res folder can list several folders for each, separated by commas, and the first one that exists is used.
 */
final class LabFolders {
    static final String FILE = "commander-lab.properties";

    private LabFolders() {
    }

    /** The folder in the given system property, else the one the file names, else the given one. */
    static Path find(final String property, final String key, final String otherwise) {
        final String set = System.getProperty(property, "").trim();
        return set.isEmpty() ? listed(Path.of(ForgeConstants.ASSETS_DIR), key, Path.of(otherwise)) : Path.of(set).toAbsolutePath().normalize();
    }

    static Path listed(final Path app, final String key, final Path otherwise) {
        final Properties file = new Properties();
        if (Files.isRegularFile(app.resolve(FILE))) {
            try (Reader in = Files.newBufferedReader(app.resolve(FILE))) {
                file.load(in);
            } catch (final IOException | IllegalArgumentException e) {
                System.err.println(FILE + " can't be read: " + e);
            }
        }
        for (final String one : file.getProperty(key, "").split(",")) {
            if (!one.isBlank() && Files.isDirectory(app.resolve(one.trim()))) {
                return app.resolve(one.trim()).toAbsolutePath().normalize();
            }
        }
        return otherwise.toAbsolutePath().normalize();
    }
}
