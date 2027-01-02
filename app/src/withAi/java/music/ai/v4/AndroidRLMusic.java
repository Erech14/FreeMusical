package music.ai.v4;

import android.content.Context;
import android.util.AtomicFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;

public final class AndroidRLMusic {
    private final AtomicFile journal;
    private final AtomicFile file;
    private final AtomicFile oldFile;
    private final int dimension;
    private final String encoder;
    private final long seed;
    private RLRecommender model;

    public AndroidRLMusic(Context context, int dimension, String encoder, long seed) {
        File directory = context.getNoBackupFilesDir();
        journal = new AtomicFile(new File(directory, "local_music_sessions.bin"));
        file = new AtomicFile(new File(directory, "local_music_rl_v4.bin"));
        oldFile = new AtomicFile(new File(directory, "local_music_rl_v3.bin"));
        this.dimension = dimension;
        this.encoder = encoder;
        this.seed = seed;
    }

    public RLRecommender model() throws IOException {
        if (model != null) return model;
        try {
            model = readCompatible(file);
        } catch (FileNotFoundException absent) {
            if (file.getBaseFile().exists()) throw absent;
            RLRecommender migrated;
            try {
                migrated = readCompatible(oldFile);
            } catch (FileNotFoundException legacyAbsent) {
                if (oldFile.getBaseFile().exists()) throw legacyAbsent;
                migrated = new RLRecommender(dimension, encoder, seed);
            }
            persist(migrated);
        }
        return model;
    }

    private RLRecommender readCompatible(AtomicFile source) throws IOException {
        RLRecommender restored = RLRecommender.restore(source.readFully());
        if (restored.embeddingDimension() != dimension || !restored.embeddingModel().equals(encoder)) {
            throw new IOException("Embedding version changed; explicit reset required");
        }
        return restored;
    }

    private void persist(RLRecommender checkpoint) throws IOException {
        write(file, checkpoint.snapshot());
        model = checkpoint;
    }

    private static void write(AtomicFile target, byte[] bytes) throws IOException {
        FileOutputStream out = target.startWrite();
        try {
            out.write(bytes);
            target.finishWrite(out);
        } catch (IOException | RuntimeException error) {
            target.failWrite(out);
            throw error;
        }
    }

    public byte[] readJournal() throws IOException {
        byte[] bytes;
        try {
            bytes = journal.readFully();
        } catch (FileNotFoundException absent) {
            if (journal.getBaseFile().exists()) throw absent;
            return null;
        }
        if (bytes.length < 8) throw new IOException("Journal truncated");
        int size = bytes.length - 8;
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, size);
        if (crc.getValue() != new DataInputStream(new ByteArrayInputStream(bytes, size, 8)).readLong())
            throw new IOException("Journal CRC mismatch");
        return Arrays.copyOf(bytes, size);
    }

    public void writeJournal(byte[] bytes) throws IOException {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(bytes.length + 8);
        buffer.write(bytes);
        new DataOutputStream(buffer).writeLong(crc.getValue());
        write(journal, buffer.toByteArray());
    }

    public void started(String sessionId, String trackId) throws IOException {
        RLRecommender next = RLRecommender.restore(model().snapshot());
        if (next.recordStarted(sessionId, trackId)) persist(next);
    }

    public void feedback(String eventId, RLRecommender.State original, RLRecommender.Played played,
                         RLRecommender.State nextState, RLRecommender.Catalog catalog) throws IOException {
        RLRecommender next = RLRecommender.restore(model().snapshot());
        if (next.learn(eventId, original, played, nextState, catalog)) persist(next);
    }

    public void reset() throws IOException {
        journal.delete();
        persist(new RLRecommender(dimension, encoder, seed));
        oldFile.delete();
    }
}
