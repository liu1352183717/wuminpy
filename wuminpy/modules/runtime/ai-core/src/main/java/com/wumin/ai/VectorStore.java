package com.wumin.ai;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import com.wumin.core.AppContext;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight vector store using SQLite for mobile.
 * Stores (id, category, text, summary, embedding_json) and supports
 * cosine similarity search — no C extensions needed.
 *
 * Python calls via AIAgentBridge:
 *   - storeEmbedding(id, category, text, summary, embeddingJson)
 *   - searchSimilar(queryEmbeddingJson, category, topK)
 *   - deleteEmbedding(id)
 */
public class VectorStore {
    private static final String TAG = "VectorStore";
    private static final String DB_NAME = "ai_vectors.db";
    private static final int DB_VERSION = 1;

    private static volatile VectorStore sInstance;
    private final SQLiteOpenHelper mHelper;

    private VectorStore() {
        Context ctx = AppContext.get();
        mHelper = new VectorDBHelper(ctx != null ? ctx.getApplicationContext() : null);
    }

    public static VectorStore getInstance() {
        if (sInstance == null) {
            synchronized (VectorStore.class) {
                if (sInstance == null) sInstance = new VectorStore();
            }
        }
        return sInstance;
    }

    /** Store an embedding vector for later retrieval. */
    public void store(String id, String category, String text, String summary, String embeddingJson) {
        SQLiteDatabase db = mHelper.getWritableDatabase();
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO embeddings (id, category, text, summary, embedding, weight, access_count, last_accessed, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, 1.0, 0, ?, ?)",
                new Object[]{id, category, text, summary, embeddingJson,
                        System.currentTimeMillis(), System.currentTimeMillis()}
            );
            Log.d(TAG, "Stored embedding: " + id + " category=" + category);
        } catch (Exception e) {
            Log.e(TAG, "store embedding failed", e);
        }
    }

    /** Search for similar embeddings using cosine similarity. Returns JSON array of matches. */
    public String search(String queryEmbeddingJson, String category, int topK) {
        List<float[]> candidates = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        List<String> summaries = new ArrayList<>();
        List<Float> weightFactors = new ArrayList<>();

        SQLiteDatabase db = mHelper.getReadableDatabase();
        String where = (category != null && !category.isEmpty())
                ? "WHERE category = ?" : "";
        String[] args = (category != null && !category.isEmpty())
                ? new String[]{category} : null;

        Cursor cursor = db.rawQuery(
                "SELECT id, text, summary, embedding, weight, access_count FROM embeddings " + where +
                " ORDER BY weight DESC, updated_at DESC LIMIT 500", args);

        try {
            while (cursor.moveToNext()) {
                String embJson = cursor.getString(3);
                if (embJson == null || embJson.isEmpty()) continue;
                try {
                    float[] vec = jsonToFloatArray(embJson);
                    if (vec != null && vec.length > 0) {
                        candidates.add(vec);
                        ids.add(cursor.getString(0));
                        texts.add(cursor.getString(1));
                        summaries.add(cursor.getString(2));
                        float weight = cursor.getFloat(4);
                        float factor = 0.5f + 0.5f * weight;
                        int accessCount = cursor.getInt(5);
                        float boost = 1.0f + Math.min(accessCount * 0.05f, 0.3f);
                        weightFactors.add(factor * boost);
                    }
                } catch (Exception ignored) {}
            }
        } finally {
            cursor.close();
        }

        if (candidates.isEmpty()) return "[]";

        float[] queryVec = jsonToFloatArray(queryEmbeddingJson);
        if (queryVec == null) return "[]";

        // Compute cosine similarity, apply weight factors, sort by score
        List<ScoredItem> scored = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            float sim = cosineSimilarity(queryVec, candidates.get(i));
            if (sim == 0 && queryVec.length != candidates.get(i).length) {
                Log.w(TAG, "Dimension mismatch: query=" + queryVec.length +
                        " db=" + candidates.get(i).length + " id=" + ids.get(i));
            }
            float finalScore = sim * weightFactors.get(i);
            scored.add(new ScoredItem(ids.get(i), texts.get(i), summaries.get(i), finalScore));
        }
        scored.sort((a, b) -> Float.compare(b.score, a.score));

        // Return top K
        int limit = Math.min(topK, scored.size());
        JSONArray result = new JSONArray();
        for (int i = 0; i < limit; i++) {
            ScoredItem item = scored.get(i);
            if (item.score < 0.3f) continue; // Filter very low relevance
            try {
                JSONObject obj = new JSONObject();
                obj.put("id", item.id);
                obj.put("text", item.text);
                obj.put("summary", item.summary);
                obj.put("score", Math.round(item.score * 1000) / 1000.0);
                result.put(obj);
            } catch (Exception ignored) {}
        }
        return result.toString();
    }

    /** Update access time and increment count for a memory when it's recalled. */
    public void touch(String id) {
        SQLiteDatabase db = mHelper.getWritableDatabase();
        db.execSQL(
            "UPDATE embeddings SET access_count = access_count + 1, last_accessed = ? WHERE id = ?",
            new Object[]{System.currentTimeMillis(), id}
        );
    }

    /** Manually set weight for a memory (user correction). 0 = garbage, 1 = normal, 2 = important. */
    public void setWeight(String id, float weight) {
        SQLiteDatabase db = mHelper.getWritableDatabase();
        db.execSQL("UPDATE embeddings SET weight = ? WHERE id = ?",
                new Object[]{weight, id});
    }

    /** List all memories with metadata for UI management. Returns JSON array. */
    public String listAll() {
        SQLiteDatabase db = mHelper.getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT id, category, summary, text, weight, access_count, last_accessed, updated_at " +
                "FROM embeddings ORDER BY weight DESC, updated_at DESC", null);
        JSONArray arr = new JSONArray();
        try {
            while (c.moveToNext()) {
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("id", c.getString(0));
                    obj.put("category", c.getString(1));
                    obj.put("summary", c.getString(2));
                    String txt = c.getString(3);
                    obj.put("text", txt != null ? txt.substring(0, Math.min(200, txt.length())) : "");
                    obj.put("weight", c.getFloat(4));
                    obj.put("access_count", c.getInt(5));
                    obj.put("last_accessed", c.getLong(6));
                    obj.put("updated_at", c.getLong(7));
                    arr.put(obj);
                } catch (org.json.JSONException ignored) {}
            }
        } finally {
            c.close();
        }
        return arr.toString();
    }

    /** Delete an embedding by id. */
    public void delete(String id) {
        SQLiteDatabase db = mHelper.getWritableDatabase();
        db.execSQL("DELETE FROM embeddings WHERE id = ?", new Object[]{id});
    }

    /** Get count of stored embeddings. */
    public int count(String category) {
        SQLiteDatabase db = mHelper.getReadableDatabase();
        String sql = "SELECT COUNT(*) FROM embeddings";
        String[] args = null;
        if (category != null && !category.isEmpty()) {
            sql += " WHERE category = ?";
            args = new String[]{category};
        }
        Cursor c = db.rawQuery(sql, args);
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    // ── Math ──────────────────────────────────────────────────

    private static float[] jsonToFloatArray(String json) {
        try {
            JSONArray arr = new JSONArray(json);
            float[] vec = new float[arr.length()];
            for (int i = 0; i < arr.length(); i++) {
                vec[i] = (float) arr.getDouble(i);
            }
            return vec;
        } catch (Exception e) {
            return null;
        }
    }

    private static float cosineSimilarity(float[] a, float[] b) {
        if (a.length != b.length) return 0;
        float dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) return 0;
        return dot / (float)(Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static class ScoredItem {
        final String id, text, summary;
        final float score;
        ScoredItem(String id, String text, String summary, float score) {
            this.id = id; this.text = text; this.summary = summary; this.score = score;
        }
    }

    // ── SQLite Helper ────────────────────────────────────────

    private static class VectorDBHelper extends SQLiteOpenHelper {
        VectorDBHelper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS embeddings (" +
                "  id TEXT PRIMARY KEY," +
                "  category TEXT NOT NULL DEFAULT 'general'," +
                "  text TEXT," +
                "  summary TEXT," +
                "  embedding TEXT NOT NULL," +
                "  weight REAL NOT NULL DEFAULT 1.0," +
                "  access_count INTEGER NOT NULL DEFAULT 0," +
                "  last_accessed INTEGER NOT NULL DEFAULT 0," +
                "  updated_at INTEGER" +
                ")"
            );
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_emb_category ON embeddings(category)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            db.execSQL("DROP TABLE IF EXISTS embeddings");
            onCreate(db);
        }
    }
}
