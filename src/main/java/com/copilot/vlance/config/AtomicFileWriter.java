package com.copilot.vlance.config;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Atomic file writer for `skill-profile.yaml`:
 * creates a temp file in the same parent directory, writes UTF-8 + fsync,
 * then moves atomically into place. Cleans up temp file on any error.
 */
@Component
public class AtomicFileWriter {

    public void write(Path targetFile, String content) {
        if (targetFile == null) {
            throw new ConfigApplyException("Target file path must not be null");
        }
        Path absoluteTarget = targetFile.toAbsolutePath().normalize();
        Path parent = absoluteTarget.getParent();
        if (parent == null) {
            throw new ConfigApplyException("Target file must have a parent directory: " + targetFile);
        }

        Path tmpFile = null;
        try {
            Files.createDirectories(parent);
            tmpFile = Files.createTempFile(parent, ".skill-profile-", ".tmp");

            byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(tmpFile,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                while (buf.hasRemaining()) {
                    channel.write(buf);
                }
                channel.force(true);
            }

            try {
                Files.move(tmpFile, absoluteTarget,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, absoluteTarget, StandardCopyOption.REPLACE_EXISTING);
            }
            tmpFile = null; // moved successfully
        } catch (IOException ex) {
            cleanupQuietly(tmpFile);
            throw new ConfigApplyException("Atomic file write failed for " + absoluteTarget + ": " + ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            cleanupQuietly(tmpFile);
            throw new ConfigApplyException("Unexpected error during atomic file write: " + ex.getMessage(), ex);
        }
    }

    private void cleanupQuietly(Path tmpFile) {
        if (tmpFile != null) {
            try {
                Files.deleteIfExists(tmpFile);
            } catch (IOException ignored) {
                // Best-effort cleanup
            }
        }
    }
}
