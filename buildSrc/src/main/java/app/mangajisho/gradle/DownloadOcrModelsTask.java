package app.mangajisho.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Downloads the OCR model files listed in {@code gradle/ocr-models.json} into
 * {@code app/src/models/assets} (or a directory chosen with -PmjModelsDir).
 *
 * <p>The task is deliberately not an output-tracked download cache: it always
 * runs, but skips files that already exist at the expected length. That keeps a
 * normal build down to a handful of stat calls instead of hashing the 250 MB of
 * weights, while a fresh checkout still downloads exactly what is missing.
 */
public abstract class DownloadOcrModelsTask extends DefaultTask {

    private File manifest;
    private File outputDir;
    private boolean verifyExisting;

    @InputFile
    public File getManifest() {
        return manifest;
    }

    public void setManifest(File manifest) {
        this.manifest = manifest;
    }

    /** The asset directory itself is never hashed; only its individual files matter. */
    @Internal
    public File getOutputDir() {
        return outputDir;
    }

    public void setOutputDir(File outputDir) {
        this.outputDir = outputDir;
    }

    /** Hash every existing file instead of trusting its length. Slow; opt-in only. */
    @Input
    public boolean isVerifyExisting() {
        return verifyExisting;
    }

    public void setVerifyExisting(boolean verifyExisting) {
        this.verifyExisting = verifyExisting;
    }

    @TaskAction
    public void downloadModels() throws Exception {
        if (manifest == null || !manifest.isFile()) {
            throw new GradleException("OCR model manifest is missing: " + manifest);
        }
        if (outputDir == null) {
            throw new GradleException("OCR model output directory is not configured");
        }

        List<ModelFile> modelFiles = parseManifest(manifest);
        Files.createDirectories(outputDir.toPath());

        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();

        int downloaded = 0;
        int skipped = 0;

        for (ModelFile model : modelFiles) {
            Path target = resolveTarget(model.assetPath);

            if (Files.isRegularFile(target) && Files.size(target) == model.sizeBytes) {
                if (!verifyExisting || model.sha256.equals(sha256(target))) {
                    getLogger().info("OCR model present: {}", target);
                    skipped++;
                    continue;
                }
                getLogger().warn("OCR model hash mismatch, re-downloading: {}", target);
            }

            downloadOne(client, model, target);
            downloaded++;
        }

        getLogger().lifecycle(
                "OCR models ready in {} ({} downloaded, {} already present)",
                outputDir,
                downloaded,
                skipped
        );
    }

    private List<ModelFile> parseManifest(File file) throws IOException {
        JSONArray array = new JSONArray(Files.readString(file.toPath()));
        List<ModelFile> result = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.getJSONObject(i);
            String id = object.getString("id");
            String fileName = object.getString("fileName");
            String url = object.getString("url");
            String sha256 = object.getString("sha256");
            long sizeBytes = object.getLong("sizeBytes");
            String assetPath = object.getString("assetPath");

            if (!url.startsWith("https://")) {
                throw new GradleException(id + " has a non-HTTPS URL: " + url);
            }
            if (!sha256.matches("[0-9a-f]{64}")) {
                throw new GradleException(id + " has an invalid SHA-256: " + sha256);
            }
            if (sizeBytes <= 0) {
                throw new GradleException(id + " has an invalid size: " + sizeBytes);
            }
            Path relativePath = Path.of(assetPath).normalize();
            if (assetPath.isBlank()
                    || relativePath.isAbsolute()
                    || relativePath.startsWith("..")
                    || !relativePath.getFileName().toString().equals(fileName)) {
                throw new GradleException(id + " has an unsafe or inconsistent asset path: " + assetPath);
            }
            result.add(new ModelFile(id, url, sha256, sizeBytes, assetPath));
        }
        return result;
    }

    private Path resolveTarget(String assetPath) {
        Path root = outputDir.toPath().toAbsolutePath().normalize();
        Path target = root.resolve(assetPath).normalize();
        if (!target.startsWith(root)) {
            throw new GradleException("OCR model path escapes the asset directory: " + assetPath);
        }
        return target;
    }

    private void downloadOne(HttpClient client, ModelFile model, Path target) throws Exception {
        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");

        IOException lastError = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                Files.deleteIfExists(part);
                getLogger().lifecycle(
                        "Downloading OCR model {} ({} MiB) -> {}",
                        model.id,
                        String.format(Locale.ROOT, "%.1f", model.sizeBytes / (1024.0 * 1024.0)),
                        target
                );
                downloadTo(client, model, part);
                verify(part, model);
                moveIntoPlace(part, target);
                return;
            } catch (IOException error) {
                Files.deleteIfExists(part);
                lastError = error;
                if (attempt < 3) {
                    getLogger().warn(
                            "Download of {} failed (attempt {}/3): {}. Retrying...",
                            model.id,
                            attempt,
                            error.getMessage()
                    );
                    Thread.sleep(1000L * attempt);
                }
            } catch (GradleException error) {
                Files.deleteIfExists(part);
                throw error;
            } catch (InterruptedException error) {
                Files.deleteIfExists(part);
                throw error;
            }
        }
        throw new GradleException(
                "Could not download OCR model " + model.id + " from " + model.url,
                lastError
        );
    }

    private void downloadTo(HttpClient client, ModelFile model, Path part) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(model.url))
                .timeout(Duration.ofMinutes(30))
                .header("User-Agent", "MangaJisho-Gradle-ModelFetcher")
                .GET()
                .build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        int status = response.statusCode();
        if (status != 200) {
            try (InputStream ignored = response.body()) {
                // nothing to read
            }
            throw new IOException("HTTP " + status + " for " + model.url);
        }

        long count = 0;
        byte[] buffer = new byte[64 * 1024];
        try (InputStream input = response.body();
             OutputStream output = Files.newOutputStream(part)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                count += read;
            }
        }

        if (count != model.sizeBytes) {
            throw new IOException(
                    "Expected " + model.sizeBytes + " bytes for " + model.id + ", got " + count
            );
        }
    }

    private void verify(Path file, ModelFile model) throws IOException {
        if (Files.size(file) != model.sizeBytes) {
            throw new IOException(
                    "Expected " + model.sizeBytes + " bytes for " + model.id + ", got " + Files.size(file)
            );
        }
        String actual = sha256(file);
        if (!actual.equals(model.sha256)) {
            throw new GradleException(
                    "SHA-256 mismatch for " + model.id + ": expected " + model.sha256 + ", got " + actual
            );
        }
    }

    private static void moveIntoPlace(Path part, Path target) throws IOException {
        try {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailure) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest = newSha256();
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return toHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            builder.append(String.format(Locale.ROOT, "%02x", b));
        }
        return builder.toString();
    }

    private static final class ModelFile {
        private final String id;
        private final String url;
        private final String sha256;
        private final long sizeBytes;
        private final String assetPath;

        private ModelFile(
                String id,
                String url,
                String sha256,
                long sizeBytes,
                String assetPath
        ) {
            this.id = id;
            this.url = url;
            this.sha256 = sha256;
            this.sizeBytes = sizeBytes;
            this.assetPath = assetPath;
        }
    }
}
