package io.github.mebsic.core.tool;

import io.github.mebsic.core.manager.MongoManager;
import io.github.mebsic.core.store.MapConfigStore;
import org.bson.Document;

public final class LimboSpawnResolverCli {
    private LimboSpawnResolverCli() {
    }

    public static void main(String[] args) {
        MongoManager mongo = new MongoManager(System.getenv("MONGO_URI"), System.getenv("MONGO_DATABASE"));
        try {
            Document spawn = new MapConfigStore(mongo).loadLimboSpawn();
            if (spawn == null) {
                throw new IllegalStateException("Save the Limbo spawn on the build server with /edit LIMBO first.");
            }
            System.out.println(requireNumber(spawn, "x").doubleValue() + " " + requireNumber(spawn, "y").doubleValue()
                    + " " + requireNumber(spawn, "z").doubleValue() + " " + requireNumber(spawn, "yaw").floatValue()
                    + " " + requireNumber(spawn, "pitch").floatValue());
        } finally {
            mongo.close();
        }
    }

    private static Number requireNumber(Document spawn, String key) {
        Object value = spawn.get(key);
        if (!(value instanceof Number)) {
            throw new IllegalStateException("Limbo spawn requires a numeric " + key + ".");
        }
        return (Number) value;
    }
}
