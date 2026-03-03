package dev.vegui.supabase;

import dev.vegui.SupabaseFactory;
import io.github.jan.supabase.SupabaseClient;

public class SupabaseConnection {

    private final String url;
    private final String key;

    private SupabaseClient client;

    public SupabaseConnection(String url, String key) {
        this.url = url;
        this.key = key;
        try {
            this.client = SupabaseFactory.create(url, key);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public SupabaseClient getClient() {
        return client;
    }

    public String getUrl() {
        return url;
    }

    public String getKey() {
        return key;
    }
}
