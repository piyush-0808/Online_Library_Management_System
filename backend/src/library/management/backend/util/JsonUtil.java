package library.management.backend.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.ExclusionStrategy;
import com.google.gson.FieldAttributes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.Reader;
import java.util.Locale;
import library.management.backend.exception.ApiException;

/** Shared UTF-8 JSON parsing and serialization. Credential fields are serialization-excluded. */
public final class JsonUtil {
    private static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .addSerializationExclusionStrategy(new SecretFieldExclusion())
            .create();

    private JsonUtil() { }

    public static String toJson(Object value) {
        return GSON.toJson(value);
    }

    public static <T> T fromJson(String json, Class<T> type) {
        try {
            T value = GSON.fromJson(json, type);
            if (value == null) {
                throw ApiException.badRequest("A JSON request body is required.");
            }
            return value;
        } catch (JsonParseException | IllegalStateException exception) {
            throw ApiException.badRequest("Request body contains malformed JSON.");
        }
    }

    public static <T> T readJson(HttpServletRequest request, Class<T> type) {
        RequestValidator.requireJsonContentType(request);
        try {
            Reader reader = request.getReader();
            T value = GSON.fromJson(reader, type);
            if (value == null) {
                throw ApiException.badRequest("A JSON request body is required.");
            }
            return value;
        } catch (JsonParseException | IllegalStateException exception) {
            throw ApiException.badRequest("Request body contains malformed JSON.");
        } catch (IOException exception) {
            throw ApiException.badRequest("Request body could not be read.");
        }
    }

    public static void writeJson(
            HttpServletResponse response, int statusCode, Object body) throws IOException {
        response.setStatus(statusCode);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        GSON.toJson(body, response.getWriter());
    }

    private static final class SecretFieldExclusion implements ExclusionStrategy {
        @Override
        public boolean shouldSkipField(FieldAttributes field) {
            String name = field.getName().toLowerCase(Locale.ROOT);
            return name.contains("password") || name.contains("salt")
                    || name.contains("secret") || name.contains("credential");
        }

        @Override
        public boolean shouldSkipClass(Class<?> type) {
            return false;
        }
    }
}
