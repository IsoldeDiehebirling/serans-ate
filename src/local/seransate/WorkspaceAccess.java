package local.seransate;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** A single user-selected directory, accessed only through its persisted Android grant. */
final class WorkspaceAccess {
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final int MAX_ENTRIES = 128;
    private static final int MAX_BYTES = 64 * 1024;
    private static final String DIRECTORY = "directory";
    private static final String LABEL = "label";
    private static final String WRITABLE = "writable";
    private static final String[] ROOT_COLUMNS = {Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS};
    private static final String[] FILE_COLUMNS = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_FLAGS
    };

    private final Resources resources;
    private final ContentResolver resolver;
    private final SharedPreferences settings;

    WorkspaceAccess(Context context) {
        resources = context.getResources();
        resolver = context.getContentResolver();
        settings = context.getSharedPreferences("serans-workspace", Context.MODE_PRIVATE);
    }

    Intent pickDirectory(boolean writable) {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                READ | (writable ? WRITE : 0) | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
    }

    synchronized JSONObject acceptDirectory(Intent data, boolean writableRequested)
            throws IOException, JSONException {
        Uri tree = data == null ? null : data.getData();
        if (tree == null || !"content".equals(tree.getScheme()) || !DocumentsContract.isTreeUri(tree)
                || (data.getFlags() & READ) == 0) {
            throw new IOException(resources.getString(R.string.workspace_no_grant));
        }

        Uri previous = savedTree();
        int oldFlags = persistedFlags(tree);
        int newFlags = data.getFlags() & (writableRequested ? READ | WRITE : READ);
        int addedFlags = newFlags & ~oldFlags;
        try {
            resolver.takePersistableUriPermission(tree, newFlags);
            String label;
            boolean writable;
            try (Cursor cursor = resolver.query(rootDocument(tree), ROOT_COLUMNS, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) {
                    throw new IOException(resources.getString(R.string.workspace_open_directory_failed));
                }
                label = cursor.getString(0);
                writable = (newFlags & WRITE) != 0
                        && (cursor.getInt(1) & Document.FLAG_DIR_SUPPORTS_CREATE) != 0;
            }
            SharedPreferences.Editor editor = settings.edit().putString(DIRECTORY, tree.toString())
                    .putBoolean(WRITABLE, writable);
            if (label == null || label.isEmpty()) editor.remove(LABEL);
            else editor.putString(LABEL, label);
            if (!editor.commit()) {
                throw new IOException(resources.getString(R.string.workspace_save_grant_failed));
            }
        } catch (RuntimeException | IOException failure) {
            release(tree, addedFlags);
            if (failure instanceof IOException) throw (IOException) failure;
            throw new IOException(resources.getString(R.string.workspace_retain_grant_failed), failure);
        }

        if (previous != null && !previous.equals(tree)) release(previous, persistedFlags(previous));
        if (!settings.getBoolean(WRITABLE, false)) release(tree, persistedFlags(tree) & WRITE);
        return state();
    }

    synchronized JSONObject state() throws JSONException {
        int flags = persistedFlags(savedTree());
        boolean selected = (flags & READ) != 0;
        String label = selected ? settings.getString(LABEL, resources.getString(R.string.workspace_default_label)) : "";
        return new JSONObject().put("selected", selected)
                .put("writable", selected && settings.getBoolean(WRITABLE, false) && (flags & WRITE) != 0)
                .put("label", label);
    }

    synchronized void revoke() throws IOException {
        Uri previous = savedTree();
        release(previous, persistedFlags(previous));
        if (!settings.edit().clear().commit()) {
            throw new IOException(resources.getString(R.string.workspace_clear_grant_failed));
        }
    }

    synchronized JSONObject list() throws IOException, JSONException {
        Uri tree = requireTree(false);
        JSONArray entries = new JSONArray();
        try (Cursor cursor = listChildren(tree)) {
            int count = 0;
            while (cursor.moveToNext()) {
                if (count++ == MAX_ENTRIES) {
                    return new JSONObject().put("entries", entries).put("truncated", true);
                }
                if (!readable(cursor)) continue;
                entries.put(new JSONObject().put("id", entryId(tree, cursor.getString(0)))
                        .put("name", cursor.getString(1)).put("mime", cursor.getString(2))
                        .put("size", cursor.isNull(3) ? JSONObject.NULL : cursor.getLong(3))
                        .put("writable", false));
            }
        } catch (RuntimeException failure) {
            throw new IOException(resources.getString(R.string.workspace_list_files_failed), failure);
        }
        return new JSONObject().put("entries", entries).put("truncated", false);
    }

    synchronized String readText(String id) throws IOException {
        Uri tree = requireTree(false);
        try (Cursor cursor = listChildren(tree)) {
            int count = 0;
            while (count++ < MAX_ENTRIES && cursor.moveToNext()) {
                String document = cursor.getString(0);
                if (readable(cursor) && entryId(tree, document).equals(id)) {
                    return readUtf8(DocumentsContract.buildDocumentUriUsingTree(tree, document));
                }
            }
        } catch (RuntimeException failure) {
            throw new IOException(resources.getString(R.string.workspace_read_file_failed), failure);
        }
        throw new IOException(resources.getString(R.string.workspace_file_changed));
    }

    synchronized JSONObject saveNewText(String name, String text) throws IOException, JSONException {
        Uri tree = requireTree(true);
        String fileName = validName(name);
        if (text == null || text.length() > MAX_BYTES || text.indexOf('\0') >= 0) {
            throw new IOException(resources.getString(R.string.workspace_text_size_limit));
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            throw new IOException(resources.getString(R.string.workspace_text_size_limit));
        }

        Uri created = null;
        try {
            Uri result = DocumentsContract.createDocument(resolver, rootDocument(tree), "text/plain", fileName);
            if (result == null || !tree.getAuthority().equals(result.getAuthority())) {
                throw new IOException(resources.getString(R.string.workspace_provider_create_failed));
            }
            String newId = DocumentsContract.getDocumentId(result);
            if (DocumentsContract.getTreeDocumentId(tree).equals(newId)) {
                throw new IOException(resources.getString(R.string.workspace_provider_invalid_file));
            }
            created = DocumentsContract.buildDocumentUriUsingTree(tree, newId);
            try (OutputStream stream = resolver.openOutputStream(created, "wt")) {
                if (stream == null) {
                    throw new IOException(resources.getString(R.string.workspace_provider_write_failed));
                }
                stream.write(bytes);
            }
        } catch (RuntimeException | IOException failure) {
            if (created != null) {
                try {
                    DocumentsContract.deleteDocument(resolver, created);
                } catch (IOException | RuntimeException ignored) {
                    // A provider can refuse deletion. Existing workspace files remain untouched.
                }
            }
            if (failure instanceof IOException) throw (IOException) failure;
            throw new IOException(resources.getString(R.string.workspace_save_file_failed), failure);
        }

        String savedName = fileName;
        try (Cursor cursor = resolver.query(created, ROOT_COLUMNS, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) savedName = cursor.getString(0);
        } catch (RuntimeException ignored) {
            // The content was written before this optional display-name query.
        }
        return new JSONObject().put("name", savedName);
    }

    private Uri savedTree() {
        String saved = settings.getString(DIRECTORY, "");
        return saved.isEmpty() ? null : Uri.parse(saved);
    }

    private int persistedFlags(Uri tree) {
        if (tree == null) return 0;
        for (UriPermission permission : resolver.getPersistedUriPermissions()) {
            if (tree.equals(permission.getUri())) {
                return (permission.isReadPermission() ? READ : 0) | (permission.isWritePermission() ? WRITE : 0);
            }
        }
        return 0;
    }

    private void release(Uri tree, int flags) {
        if (tree == null || flags == 0) return;
        try {
            resolver.releasePersistableUriPermission(tree, flags);
        } catch (SecurityException ignored) {
            // Android may already have removed the grant while a provider was unavailable.
        }
    }

    private Uri requireTree(boolean write) throws IOException {
        Uri tree = savedTree();
        int flags = persistedFlags(tree);
        if ((flags & READ) == 0) {
            throw new IOException(resources.getString(R.string.workspace_grant_required));
        }
        if (write && ((flags & WRITE) == 0 || !settings.getBoolean(WRITABLE, false))) {
            throw new IOException(resources.getString(R.string.workspace_read_only));
        }
        return tree;
    }

    private Cursor listChildren(Uri tree) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Cursor cursor = resolver.query(children, FILE_COLUMNS, null, null, null);
        if (cursor == null) {
            throw new IOException(resources.getString(R.string.workspace_provider_empty_directory));
        }
        return cursor;
    }

    private static Uri rootDocument(Uri tree) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    }

    private static boolean readable(Cursor row) {
        String mime = row.getString(2);
        return !row.isNull(0) && !row.isNull(1) && mime != null
                && (mime.startsWith("text/") || mime.equals("application/json") || mime.equals("application/xml"))
                && (row.getInt(4) & Document.FLAG_VIRTUAL_DOCUMENT) == 0
                && (row.isNull(3) || row.getLong(3) <= MAX_BYTES);
    }

    private static String entryId(Uri tree, String document) {
        try {
            byte[] bytes = (tree.toString() + '\n' + document).getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    private String readUtf8(Uri document) throws IOException {
        try (InputStream stream = resolver.openInputStream(document)) {
            if (stream == null) {
                throw new IOException(resources.getString(R.string.workspace_provider_empty_file));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (bytes.size() + count > MAX_BYTES) {
                    throw new IOException(resources.getString(R.string.workspace_file_size_limit));
                }
                bytes.write(buffer, 0, count);
            }
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
            if (text.indexOf('\0') >= 0) {
                throw new IOException(resources.getString(R.string.workspace_file_not_text));
            }
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        } catch (java.nio.charset.CharacterCodingException failure) {
            throw new IOException(resources.getString(R.string.workspace_file_not_utf8), failure);
        }
    }

    private String validName(String input) throws IOException {
        String name = input == null ? "" : input.trim();
        if (name.isEmpty() || name.length() > 96 || name.startsWith(".") || name.contains("/")
                || name.contains("\\") || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IOException(resources.getString(R.string.workspace_invalid_file_name));
        }
        return name.toLowerCase(Locale.ROOT).endsWith(".txt") ? name : name + ".txt";
    }
}
