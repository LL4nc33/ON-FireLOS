package org.lineageos.jelly.passkeys;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.AEADBadTagException;

/**
 * File with all passkeys. Plain Java.
 *
 * <pre>
 *   File (version 2):
 *     magic "JPKS"(4) | format(1)=2
 *     | headerLen(4) | vault header
 *     | failures(4) | failBoot(4) | failElapsed(8)   (unencrypted, for the lockout)
 *     | sealedLen(4) | sealed blob          (AES-256-GCM under DK,
 *                                                 AAD = "JPKS" | format)
 *   Blob plaintext:
 *     magic "JPKR"(4) | format(1)=2 | count(4) | count * record
 *   Record:
 *     bytes credId | str rpId | bytes userHandle | nstr userName | nstr displayName
 *     | created(8) | lastUsed(8) | counter(8) | bytes pkcs8
 *   bytes/str = length(4) + content (str UTF-8); nstr with length -1 = null.
 *   All numbers big endian.
 * </pre>
 *
 * A single blob holds all records including metadata: without the passphrase,
 * nothing is readable except the header and the failure counter. Any deviation in the
 * structure (magic, version, lengths, surplus bytes, GCM tag) throws an
 * {@link IOException}; a damaged file never yields an empty list.
 * The blob is sealed with the file's magic and format version as additional data:
 * transplanted into a file of a different format, it does not open.
 *
 * <p>The lockout counts by the monotonic clock ({@link Lockout}): {@code failBoot}
 * is the boot ID, {@code failElapsed} the time since boot at the last
 * failure (or when reset after a reboot). The wall clock plays no role.
 *
 * <p>Writing is atomic: write {@code <file>.tmp}, {@code fsync},
 * replace by renaming. If the rename fails, the old file stays.
 * All instances share one lock so that writes do not interleave.
 */
public final class PasskeyStore {
    static final byte[] FILE_MAGIC = {'J', 'P', 'K', 'S'};
    static final byte[] BLOB_MAGIC = {'J', 'P', 'K', 'R'};
    static final int FORMAT = 2;
    /** Additional data (AAD) of the blob: file magic and format version. */
    private static final byte[] BLOB_AAD = {'J', 'P', 'K', 'S', (byte) FORMAT};
    /** Protection against huge allocations when reading a tampered file. */
    static final int MAX_FILE = 16 * 1024 * 1024;

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Object LOCK = new Object();

    private final File file;
    private final File tmp;

    public PasskeyStore(File file) {
        this.file = file;
        this.tmp = new File(file.getPath() + ".tmp");
    }

    /** Is there a vault file (and thus a passphrase)? */
    public boolean exists() {
        return file.isFile();
    }

    /** Header of the file. No file: {@link FileNotFoundException}; damaged: IOException. */
    public Vault.Header header() throws IOException {
        synchronized (LOCK) {
            return Vault.Header.decode(read().header);
        }
    }

    /**
     * Decrypts all passkeys. Foreign data key or tampered blob:
     * IOException. The caller calls {@link Passkey#wipe()} after use.
     */
    public List<Passkey> load(Vault.Unlocked vault) throws IOException, GeneralSecurityException {
        byte[] sealed;
        synchronized (LOCK) {
            sealed = read().sealed;
        }
        byte[] plain;
        try {
            plain = vault.open(sealed, BLOB_AAD.clone());
        } catch (AEADBadTagException e) {
            throw new IOException("passkey records damaged or foreign key", e);
        }
        try {
            return decodeRecords(plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    /**
     * Writes all passkeys as one blob, together with {@code header} (must be the
     * current header of {@code vault}, e.g. after {@code rewrap}). The
     * failure counter is kept. A damaged existing file is not
     * silently overwritten (IOException; way out: {@link #deleteAll()}).
     */
    public void save(Vault.Header header, List<Passkey> keys, Vault.Unlocked vault)
            throws IOException, GeneralSecurityException {
        if (header == null || vault == null || keys == null) {
            throw new IllegalArgumentException("null argument");
        }
        byte[] h = header.encode();
        if (!Arrays.equals(h, vault.header().encode())) {
            throw new IllegalArgumentException("header does not belong to this vault");
        }
        // Make the buffer large enough from the start, so that no unzeroed copies
        // of the private keys are left in memory when it grows.
        Buf plain = new Buf(upperBound(keys));
        byte[] exact = null;
        byte[] sealed;
        try {
            encodeRecords(keys, plain);
            exact = plain.toByteArray();
            sealed = vault.seal(exact, BLOB_AAD.clone());
        } finally {
            plain.wipe();
            if (exact != null) {
                Arrays.fill(exact, (byte) 0);
            }
        }
        synchronized (LOCK) {
            int failures = 0;
            int failBoot = 0;
            long failElapsed = 0L;
            if (file.exists()) {
                Parsed old = read();
                failures = old.failures;
                failBoot = old.failBoot;
                failElapsed = old.failElapsed;
            }
            writeAtomic(encodeFile(h, failures, failBoot, failElapsed, sealed));
        }
    }

    /** Deletes the file (and a leftover temp file). Allowed without a passphrase. */
    public void deleteAll() throws IOException {
        synchronized (LOCK) {
            if (tmp.exists() && !tmp.delete()) {
                throw new IOException("cannot delete " + tmp);
            }
            if (file.exists() && !file.delete()) {
                throw new IOException("cannot delete " + file);
            }
        }
    }

    /** Consecutive failed attempts; 0 without a file. */
    public int failures() throws IOException {
        synchronized (LOCK) {
            return file.exists() ? read().failures : 0;
        }
    }

    /** Failure counter and lockout anchor from exactly one read. */
    public static final class Failures {
        public final int count;
        public final int boot;
        public final long elapsed;

        Failures(int count, int boot, long elapsed) {
            this.count = count;
            this.boot = boot;
            this.elapsed = elapsed;
        }
    }

    /** Counter and anchor; without a file 0/0/0. */
    public Failures failureState() throws IOException {
        synchronized (LOCK) {
            if (!file.exists()) {
                return new Failures(0, 0, 0L);
            }
            Parsed p = read();
            return new Failures(p.failures, p.failBoot, p.failElapsed);
        }
    }

    /**
     * Remaining lockout time in ms (0 without a file). If the anchor comes from
     * a different boot, the full wait time applies from {@code now}: the new
     * anchor is stored for that, so that it runs down from now on.
     */
    public long waitMillis(Lockout.Clock now) throws IOException {
        synchronized (LOCK) {
            if (!file.exists()) {
                return 0L;
            }
            Parsed p = read();
            if (Lockout.needsAnchor(p.failures, p.failBoot, p.failElapsed, now)) {
                int boot = Lockout.anchorBoot(now);
                writeAtomic(encodeFile(p.header, p.failures, boot, now.elapsed, p.sealed));
                return Lockout.waitMillis(p.failures, boot, now.elapsed, now);
            }
            return Lockout.waitMillis(p.failures, p.failBoot, p.failElapsed, now);
        }
    }

    /**
     * Counts a failed attempt - before unlocking, so that an abort in the middle
     * of the attempt (process killed) still counts. Returns the previous state,
     * for {@link #restoreFailures}, if the attempt was not a guessing attempt at all.
     */
    public Failures recordFailure(Lockout.Clock now) throws IOException {
        synchronized (LOCK) {
            Parsed p = read();
            int f = p.failures == Integer.MAX_VALUE ? p.failures : p.failures + 1;
            writeAtomic(encodeFile(p.header, f, now.boot, now.elapsed, p.sealed));
            return new Failures(p.failures, p.failBoot, p.failElapsed);
        }
    }

    /** Resets counter and anchor to an earlier state. */
    public void restoreFailures(Failures before) throws IOException {
        synchronized (LOCK) {
            Parsed p = read();
            writeAtomic(encodeFile(p.header, before.count, before.boot, before.elapsed,
                    p.sealed));
        }
    }

    public void resetFailures() throws IOException {
        synchronized (LOCK) {
            Parsed p = read();
            if (p.failures == 0 && p.failBoot == 0 && p.failElapsed == 0L) {
                return;
            }
            writeAtomic(encodeFile(p.header, 0, 0, 0L, p.sealed));
        }
    }

    // ---- File ----

    private static final class Parsed {
        byte[] header;
        int failures;
        int failBoot;
        long failElapsed;
        byte[] sealed;
    }

    private Parsed read() throws IOException {
        if (!file.isFile()) {
            throw new FileNotFoundException("no passkey store");
        }
        long len = file.length();
        if (len > MAX_FILE) {
            throw new IOException("passkey store too large");
        }
        byte[] all = new byte[(int) len];
        try (FileInputStream in = new FileInputStream(file)) {
            int off = 0;
            while (off < all.length) {
                int n = in.read(all, off, all.length - off);
                if (n < 0) {
                    throw new IOException("passkey store shrank while reading");
                }
                off += n;
            }
            if (in.read() != -1) {
                throw new IOException("passkey store grew while reading");
            }
        }
        Reader r = new Reader(all);
        if (!Arrays.equals(FILE_MAGIC, r.raw(FILE_MAGIC.length))) {
            throw new IOException("not a passkey store");
        }
        if (r.u8() != FORMAT) {
            throw new IOException("unsupported passkey store format");
        }
        Parsed p = new Parsed();
        p.header = r.bytes();
        try {
            Vault.Header.decode(p.header);
        } catch (IllegalArgumentException e) {
            throw new IOException("damaged vault header: " + e.getMessage());
        }
        p.failures = r.i32();
        p.failBoot = r.i32();
        p.failElapsed = r.i64();
        if (p.failures < 0) {
            throw new IOException("damaged failure counter");
        }
        p.sealed = r.bytes();
        if (p.sealed.length < Vault.NONCE_LEN + Vault.TAG_LEN) {
            throw new IOException("sealed blob too short");
        }
        r.end();
        return p;
    }

    private static byte[] encodeFile(byte[] header, int failures, int failBoot,
            long failElapsed, byte[] sealed) {
        Buf b = new Buf();
        b.write(FILE_MAGIC, 0, FILE_MAGIC.length);
        b.write(FORMAT);
        b.bytes(header);
        b.i32(failures);
        b.i32(failBoot);
        b.i64(failElapsed);
        b.bytes(sealed);
        return b.toByteArray();
    }

    private void writeAtomic(byte[] data) throws IOException {
        boolean ok = false;
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data);
                out.flush();
                out.getFD().sync();
            }
            if (!tmp.renameTo(file)) {
                throw new IOException("cannot replace " + file);
            }
            ok = true;
        } finally {
            if (!ok) {
                tmp.delete();
            }
        }
    }

    // ---- Records ----

    private static void encodeRecords(List<Passkey> keys, Buf b) {
        b.write(BLOB_MAGIC, 0, BLOB_MAGIC.length);
        b.write(FORMAT);
        b.i32(keys.size());
        for (Passkey k : keys) {
            b.bytes(k.credId);
            b.str(k.rpId);
            b.bytes(k.userHandle);
            b.str(k.userName);
            b.str(k.displayName);
            b.i64(k.created);
            b.i64(k.lastUsed);
            b.i64(k.counter);
            b.bytes(k.pkcs8);
        }
    }

    private static List<Passkey> decodeRecords(byte[] plain) throws IOException {
        Reader r = new Reader(plain);
        if (!Arrays.equals(BLOB_MAGIC, r.raw(BLOB_MAGIC.length)) || r.u8() != FORMAT) {
            throw new IOException("unknown record format");
        }
        int count = r.i32();
        // Every record needs at least 6 length fields and 3 numbers.
        if (count < 0 || count > r.remaining() / (6 * 4 + 3 * 8)) {
            throw new IOException("bad record count");
        }
        List<Passkey> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            byte[] credId = r.bytes();
            String rpId = r.str();
            byte[] userHandle = r.bytes();
            String userName = r.str();
            String displayName = r.str();
            long created = r.i64();
            long lastUsed = r.i64();
            long counter = r.i64();
            byte[] pkcs8 = r.bytes();
            if (rpId == null || counter < 0 || counter > Authenticator.MAX_COUNTER) {
                throw new IOException("damaged record " + i);
            }
            try {
                out.add(new Passkey(credId, rpId, userHandle, userName, displayName,
                        created, lastUsed, counter, pkcs8));
            } catch (IllegalArgumentException e) {
                throw new IOException("damaged record " + i);
            }
        }
        r.end();
        return out;
    }

    /** Upper limit of the plaintext length (UTF-8 at most 3 bytes per char). */
    private static int upperBound(List<Passkey> keys) {
        long n = BLOB_MAGIC.length + 1 + 4;
        for (Passkey k : keys) {
            n += 6 * 4 + 3 * 8 + k.credId.length + k.userHandle.length + k.pkcs8.length
                    + 3L * k.rpId.length()
                    + (k.userName == null ? 0 : 3L * k.userName.length())
                    + (k.displayName == null ? 0 : 3L * k.displayName.length());
        }
        if (n > MAX_FILE) {
            throw new IllegalArgumentException("too much passkey data");
        }
        return (int) n;
    }

    /** ByteArrayOutputStream whose buffer can be zeroed. */
    private static final class Buf extends ByteArrayOutputStream {
        Buf() {
            super();
        }

        Buf(int size) {
            super(size);
        }

        void i32(int v) {
            write(v >>> 24);
            write(v >>> 16);
            write(v >>> 8);
            write(v);
        }

        void i64(long v) {
            i32((int) (v >>> 32));
            i32((int) v);
        }

        void bytes(byte[] b) {
            i32(b.length);
            write(b, 0, b.length);
        }

        void str(String s) {
            if (s == null) {
                i32(-1);
            } else {
                bytes(s.getBytes(UTF8));
            }
        }

        /** Zeroes the buffer; copies from earlier growths are not reachable. */
        void wipe() {
            Arrays.fill(buf, (byte) 0);
            reset();
        }
    }

    /** Strict reader: any overrun throws IOException. */
    private static final class Reader {
        private final byte[] in;
        private int pos;

        Reader(byte[] in) {
            this.in = in;
        }

        int remaining() {
            return in.length - pos;
        }

        byte[] raw(int n) throws IOException {
            if (n < 0 || n > remaining()) {
                throw new IOException("truncated passkey data");
            }
            byte[] b = Arrays.copyOfRange(in, pos, pos + n);
            pos += n;
            return b;
        }

        int u8() throws IOException {
            return raw(1)[0] & 0xff;
        }

        int i32() throws IOException {
            byte[] b = raw(4);
            return ((b[0] & 0xff) << 24) | ((b[1] & 0xff) << 16)
                    | ((b[2] & 0xff) << 8) | (b[3] & 0xff);
        }

        long i64() throws IOException {
            return ((long) i32() << 32) | (i32() & 0xffffffffL);
        }

        byte[] bytes() throws IOException {
            int n = i32();
            if (n < 0) {
                throw new IOException("bad length");
            }
            return raw(n);
        }

        String str() throws IOException {
            int n = i32();
            if (n == -1) {
                return null;
            }
            if (n < 0) {
                throw new IOException("bad length");
            }
            return new String(raw(n), UTF8);
        }

        void end() throws IOException {
            if (pos != in.length) {
                throw new IOException("trailing bytes in passkey data");
            }
        }
    }
}
