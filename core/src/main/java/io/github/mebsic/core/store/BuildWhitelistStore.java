package io.github.mebsic.core.store;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;

public final class BuildWhitelistStore {
    private final MongoCollection<Document> collection;

    public BuildWhitelistStore(MongoCollection<Document> collection) {
        this.collection = collection;
    }

    public boolean isWhitelisted(UUID uuid) {
        return collection.find(eq("_id", uuid.toString()))
                .projection(new Document("_id", 1))
                .first() != null;
    }

    public List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        for (Document document : collection.find().projection(new Document("name", 1))) {
            Object id = document.get("_id");
            String name = document.getString("name");
            if (!(id instanceof String) || name == null || name.trim().isEmpty()) {
                continue;
            }
            try {
                entries.add(new Entry(UUID.fromString((String) id), name));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return entries;
    }

    public boolean invite(UUID uuid, String name, String addedBy) {
        Document entry = new Document("name", name)
                .append("addedBy", addedBy)
                .append("addedAt", System.currentTimeMillis());
        try {
            return collection.updateOne(eq("_id", uuid.toString()),
                    new Document("$setOnInsert", entry),
                    new UpdateOptions().upsert(true)).getUpsertedId() != null;
        } catch (MongoWriteException ex) {
            if (ex.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) {
                return false;
            }
            throw ex;
        }
    }

    public boolean remove(UUID uuid) {
        return collection.deleteOne(eq("_id", uuid.toString())).getDeletedCount() > 0;
    }

    public static final class Entry {
        private final UUID uuid;
        private final String name;

        private Entry(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }

        public UUID getUuid() {
            return uuid;
        }

        public String getName() {
            return name;
        }
    }
}
