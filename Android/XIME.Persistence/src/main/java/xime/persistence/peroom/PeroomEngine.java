package xime.persistence.peroom;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PeroomEngine {

    private static final Pattern NAMED_PARAM = Pattern.compile(":([A-Za-z][A-Za-z0-9_]*)");

    public static void createTables(SQLiteDatabase db, Class<?>[] entities) {
        for (Class<?> entity : entities) {
            PeEntity peEntity = entity.getAnnotation(PeEntity.class);
            if (peEntity != null) {
                String tableName = resolveTableName(entity);
                StringBuilder sql = new StringBuilder("CREATE TABLE IF NOT EXISTS `").append(tableName).append("` (");

                boolean first = true;
                for (Field field : entity.getDeclaredFields()) {
                    if (field.isAnnotationPresent(PeIgnore.class) || isSynthetic(field)) continue;

                    if (!first) sql.append(", ");
                    first = false;

                    sql.append("`").append(resolveColumnName(field)).append("` ");
                    sql.append(sqlTypeFor(field.getType()));

                    PeId peId = field.getAnnotation(PeId.class);
                    if (peId != null) {
                        sql.append(" PRIMARY KEY");
                        if (peId.autoGenerate()) sql.append(" AUTOINCREMENT");
                        sql.append(" NOT NULL");
                    }
                }
                sql.append(")");
                db.execSQL(sql.toString());
                ensureColumns(db, tableName, entity);
            }
        }
    }

    /** Adds any columns declared on @PeEntity classes that are missing from existing SQLite tables. */
    public static void ensureColumns(SQLiteDatabase db, String tableName, Class<?> entity) {
        java.util.Set<String> existing = new java.util.HashSet<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(`" + tableName + "`)", null)) {
            int nameCol = c.getColumnIndex("name");
            while (c.moveToNext()) {
                if (nameCol >= 0) existing.add(c.getString(nameCol));
            }
        } catch (Exception ignored) {
            return;
        }
        if (existing.isEmpty()) return;
        for (Field field : entity.getDeclaredFields()) {
            if (field.isAnnotationPresent(PeIgnore.class) || isSynthetic(field)) continue;
            if (field.isAnnotationPresent(PeId.class)) continue;
            String col = resolveColumnName(field);
            if (!existing.contains(col)) {
                try {
                    db.execSQL("ALTER TABLE `" + tableName + "` ADD COLUMN `" + col + "` " + sqlTypeFor(field.getType()));
                } catch (Exception ignored) {
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T createDaoProxy(PeroomDatabase database, Class<T> daoClass) {
        return (T) Proxy.newProxyInstance(daoClass.getClassLoader(), new Class<?>[]{daoClass}, new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                if (method.getDeclaringClass() == Object.class) {
                    return method.invoke(this, args);
                }

                if (method.isAnnotationPresent(PeQuery.class)) {
                    return handleQuery(database, method, args);
                }
                if (method.isAnnotationPresent(PeInsert.class)) {
                    return handleInsert(database, method, args);
                }
                if (method.isAnnotationPresent(PeUpdate.class)) {
                    return handleUpdate(database, method, args);
                }
                if (method.isAnnotationPresent(PeDelete.class)) {
                    return handleDelete(database, method, args);
                }
                return null;
            }
        });
    }

    // ---------------------------------------------------------------- INSERT

    private static Object handleInsert(PeroomDatabase database, Method method, Object[] args) {
        int conflict = method.getAnnotation(PeInsert.class).onConflict();
        int sqliteConflict = toSqliteConflict(conflict);
        Object arg = args != null && args.length > 0 ? args[0] : null;
        long lastId = -1L;

        if (arg instanceof List) {
            for (Object entity : (List<?>) arg) {
                lastId = insertOne(database.getDatabase(), entity, sqliteConflict);
            }
        } else if (arg != null && arg.getClass().isArray()) {
            int len = Array.getLength(arg);
            for (int i = 0; i < len; i++) {
                lastId = insertOne(database.getDatabase(), Array.get(arg, i), sqliteConflict);
            }
        } else if (arg != null) {
            lastId = insertOne(database.getDatabase(), arg, sqliteConflict);
        }

        database.getInvalidationTracker().notifyChange();

        Class<?> returnType = method.getReturnType();
        if (returnType == long.class || returnType == Long.class) return lastId;
        return null;
    }

    private static long insertOne(SQLiteDatabase db, Object entity, int sqliteConflict) {
        Class<?> entityClass = entity.getClass();
        String table = resolveTableName(entityClass);
        ContentValues values = new ContentValues();
        Field idField = findIdField(entityClass);

        for (Field field : entityClass.getDeclaredFields()) {
            if (field.isAnnotationPresent(PeIgnore.class) || isSynthetic(field)) continue;
            field.setAccessible(true);
            try {
                PeId peId = field.getAnnotation(PeId.class);
                if (peId != null && peId.autoGenerate()) {
                    Object idValue = field.get(entity);
                    boolean isZero = idValue == null
                            || (idValue instanceof Number && ((Number) idValue).longValue() == 0L);
                    if (isZero) continue; // let SQLite assign the rowid
                }
                putContentValue(values, resolveColumnName(field), field.get(entity));
            } catch (IllegalAccessException e) {
                throw new RuntimeException("Failed to read field " + field.getName() + " on " + entityClass, e);
            }
        }

        long id = db.insertWithOnConflict(table, null, values, sqliteConflict);
        if (id != -1 && idField != null) {
            try {
                idField.setAccessible(true);
                PeId peId = idField.getAnnotation(PeId.class);
                if (peId != null && peId.autoGenerate()) {
                    assignNumeric(idField, entity, id);
                }
            } catch (IllegalAccessException ignored) {
            }
        }
        return id;
    }

    // ---------------------------------------------------------------- UPDATE

    private static Object handleUpdate(PeroomDatabase database, Method method, Object[] args) {
        Object arg = args != null && args.length > 0 ? args[0] : null;
        int rows = 0;
        if (arg instanceof List) {
            for (Object entity : (List<?>) arg) rows += updateOne(database.getDatabase(), entity);
        } else if (arg != null) {
            rows = updateOne(database.getDatabase(), arg);
        }
        database.getInvalidationTracker().notifyChange();

        Class<?> returnType = method.getReturnType();
        if (returnType == int.class || returnType == Integer.class) return rows;
        return null;
    }

    private static int updateOne(SQLiteDatabase db, Object entity) {
        Class<?> entityClass = entity.getClass();
        String table = resolveTableName(entityClass);
        Field idField = findIdField(entityClass);
        if (idField == null) {
            throw new IllegalStateException("Cannot @PeUpdate " + entityClass + " without a @PeId field");
        }
        ContentValues values = new ContentValues();
        for (Field field : entityClass.getDeclaredFields()) {
            if (field.isAnnotationPresent(PeIgnore.class) || isSynthetic(field) || field.equals(idField)) continue;
            field.setAccessible(true);
            try {
                putContentValue(values, resolveColumnName(field), field.get(entity));
            } catch (IllegalAccessException e) {
                throw new RuntimeException("Failed to read field " + field.getName() + " on " + entityClass, e);
            }
        }
        try {
            idField.setAccessible(true);
            Object idValue = idField.get(entity);
            return db.update(table, values, resolveColumnName(idField) + " = ?", new String[]{String.valueOf(idValue)});
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Failed to read id field on " + entityClass, e);
        }
    }

    // ---------------------------------------------------------------- DELETE

    private static Object handleDelete(PeroomDatabase database, Method method, Object[] args) {
        Object arg = args != null && args.length > 0 ? args[0] : null;
        int rows = 0;
        if (arg instanceof List) {
            for (Object entity : (List<?>) arg) rows += deleteOne(database.getDatabase(), entity);
        } else if (arg != null) {
            rows = deleteOne(database.getDatabase(), arg);
        }
        database.getInvalidationTracker().notifyChange();

        Class<?> returnType = method.getReturnType();
        if (returnType == int.class || returnType == Integer.class) return rows;
        return null;
    }

    private static int deleteOne(SQLiteDatabase db, Object entity) {
        Class<?> entityClass = entity.getClass();
        String table = resolveTableName(entityClass);
        Field idField = findIdField(entityClass);
        if (idField == null) {
            throw new IllegalStateException("Cannot @PeDelete " + entityClass + " without a @PeId field");
        }
        try {
            idField.setAccessible(true);
            Object idValue = idField.get(entity);
            return db.delete(table, resolveColumnName(idField) + " = ?", new String[]{String.valueOf(idValue)});
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Failed to read id field on " + entityClass, e);
        }
    }

    // ----------------------------------------------------------------- QUERY

    private static Object handleQuery(PeroomDatabase database, Method method, Object[] args) {
        String rawSql = method.getAnnotation(PeQuery.class).value();
        SqlAndArgs prepared = prepareSql(rawSql, method.getParameters(), args);
        String trimmedUpper = prepared.sql.trim().toUpperCase(java.util.Locale.ROOT);
        boolean isSelect = trimmedUpper.startsWith("SELECT") || trimmedUpper.startsWith("PRAGMA");

        Type returnType = method.getGenericReturnType();
        Class<?> targetType = method.getReturnType();
        boolean isLiveData = targetType == LiveData.class;
        Type elementType = null;

        if (isLiveData && returnType instanceof ParameterizedType) {
            Type innerType = ((ParameterizedType) returnType).getActualTypeArguments()[0];
            targetType = rawClassOf(innerType);
            elementType = innerType;
        } else if (!isLiveData) {
            elementType = returnType;
        }

        if (!isSelect) {
            // A mutating raw statement (e.g. a bulk DELETE) executed through @PeQuery.
            if (isLiveData) {
                throw new IllegalStateException("A non-SELECT @PeQuery cannot return LiveData: " + method);
            }
            database.getDatabase().execSQL(prepared.sql, prepared.args.toArray());
            database.getInvalidationTracker().notifyChange();
            return null;
        }

        if (!isLiveData) {
            return executeSelect(database.getDatabase(), prepared, targetType, elementType);
        }

        MutableLiveData<Object> liveData = new MutableLiveData<>();
        Class<?> finalTargetType = targetType;
        Type finalElementType = elementType;
        Runnable refresh = () -> {
            Object result = executeSelect(database.getDatabase(), prepared, finalTargetType, finalElementType);
            liveData.postValue(result);
        };
        database.getInvalidationTracker().addObserver(refresh);
        database.getQueryExecutor().execute(refresh);
        return liveData;
    }

    private static Object executeSelect(SQLiteDatabase db, SqlAndArgs prepared, Class<?> targetType, Type elementType) {
        try (Cursor cursor = db.rawQuery(prepared.sql, prepared.args.toArray(new String[0]))) {
            if (targetType == List.class) {
                Class<?> rowType = elementType instanceof ParameterizedType
                        ? rawClassOf(((ParameterizedType) elementType).getActualTypeArguments()[0])
                        : Object.class;
                List<Object> results = new ArrayList<>();
                while (cursor.moveToNext()) {
                    results.add(mapRow(cursor, rowType));
                }
                return results;
            }

            if (isPrimitiveLike(targetType)) {
                if (cursor.moveToFirst() && cursor.getColumnCount() > 0) {
                    return coercePrimitive(targetType, cursor, 0);
                }
                return defaultPrimitive(targetType);
            }

            if (cursor.moveToFirst()) {
                return mapRow(cursor, targetType);
            }
            return null;
        }
    }

    private static Object mapRow(Cursor cursor, Class<?> entityClass) {
        try {
            Object instance = entityClass.getDeclaredConstructor().newInstance();
            for (Field field : entityClass.getDeclaredFields()) {
                if (field.isAnnotationPresent(PeIgnore.class) || isSynthetic(field)) continue;
                String column = resolveColumnName(field);
                int index = cursor.getColumnIndex(column);
                if (index < 0) continue;
                field.setAccessible(true);
                assignFromCursor(field, instance, cursor, index);
            }
            return instance;
        } catch (Exception e) {
            throw new RuntimeException("Failed to map row to " + entityClass, e);
        }
    }

    // ------------------------------------------------------------- utilities

    private static class SqlAndArgs {
        final String sql;
        final List<String> args;
        SqlAndArgs(String sql, List<String> args) {
            this.sql = sql;
            this.args = args;
        }
    }

    /**
     * Rewrites ":name" placeholders to "?" and resolves bind values.
     * Prefers matching by reflected parameter name (requires the module compiling the
     * DAO to be built with "-parameters"); falls back to positional order when parameter
     * names aren't available (e.g. reflected as arg0, arg1, ...).
     */
    private static SqlAndArgs prepareSql(String rawSql, Parameter[] parameters, Object[] args) {
        List<String> bindArgs = new ArrayList<>();
        Matcher matcher = NAMED_PARAM.matcher(rawSql);
        StringBuffer rewritten = new StringBuffer();
        int positionalCursor = 0;

        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = null;
            boolean found = false;

            for (int i = 0; i < parameters.length; i++) {
                if (parameters[i].isNamePresent() && parameters[i].getName().equals(name)) {
                    value = args[i];
                    found = true;
                    break;
                }
            }
            if (!found && positionalCursor < parameters.length) {
                value = args[positionalCursor];
                positionalCursor++;
                found = true;
            }
            if (!found) {
                throw new IllegalStateException("No argument found for :" + name + " in query: " + rawSql);
            }

            bindArgs.add(value == null ? null : String.valueOf(value));
            matcher.appendReplacement(rewritten, "?");
        }
        matcher.appendTail(rewritten);
        return new SqlAndArgs(rewritten.toString(), bindArgs);
    }

    private static String resolveTableName(Class<?> entityClass) {
        PeEntity peEntity = entityClass.getAnnotation(PeEntity.class);
        if (peEntity == null) {
            throw new IllegalStateException(entityClass + " is missing @PeEntity");
        }
        return peEntity.tableName().isEmpty() ? entityClass.getSimpleName() : peEntity.tableName();
    }

    private static String resolveColumnName(Field field) {
        PeColumn peColumn = field.getAnnotation(PeColumn.class);
        return (peColumn != null && !peColumn.name().isEmpty()) ? peColumn.name() : field.getName();
    }

    private static Field findIdField(Class<?> entityClass) {
        for (Field field : entityClass.getDeclaredFields()) {
            if (field.isAnnotationPresent(PeId.class)) return field;
        }
        return null;
    }

    private static boolean isSynthetic(Field field) {
        return field.isSynthetic() || java.lang.reflect.Modifier.isStatic(field.getModifiers());
    }

    private static String sqlTypeFor(Class<?> type) {
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class
                || type == boolean.class || type == Boolean.class) {
            return "INTEGER";
        } else if (type == float.class || type == Float.class || type == double.class || type == Double.class) {
            return "REAL";
        } else {
            return "TEXT";
        }
    }

    private static void putContentValue(ContentValues values, String column, Object value) {
        if (value == null) {
            values.putNull(column);
        } else if (value instanceof Boolean) {
            values.put(column, (Boolean) value ? 1 : 0);
        } else if (value instanceof Integer) {
            values.put(column, (Integer) value);
        } else if (value instanceof Long) {
            values.put(column, (Long) value);
        } else if (value instanceof Float) {
            values.put(column, (Float) value);
        } else if (value instanceof Double) {
            values.put(column, (Double) value);
        } else {
            values.put(column, String.valueOf(value));
        }
    }

    private static void assignFromCursor(Field field, Object instance, Cursor cursor, int index) throws IllegalAccessException {
        Class<?> type = field.getType();
        if (cursor.isNull(index)) {
            if (!type.isPrimitive()) field.set(instance, null);
            return;
        }
        if (type == int.class || type == Integer.class) {
            field.set(instance, cursor.getInt(index));
        } else if (type == long.class || type == Long.class) {
            field.set(instance, cursor.getLong(index));
        } else if (type == float.class || type == Float.class) {
            field.set(instance, cursor.getFloat(index));
        } else if (type == double.class || type == Double.class) {
            field.set(instance, cursor.getDouble(index));
        } else if (type == boolean.class || type == Boolean.class) {
            field.set(instance, cursor.getInt(index) != 0);
        } else {
            field.set(instance, cursor.getString(index));
        }
    }

    private static boolean isPrimitiveLike(Class<?> type) {
        return type == int.class || type == Integer.class || type == long.class || type == Long.class
                || type == float.class || type == Float.class || type == double.class || type == Double.class
                || type == boolean.class || type == Boolean.class || type == String.class || type == void.class;
    }

    private static Object coercePrimitive(Class<?> type, Cursor cursor, int index) {
        if (type == int.class || type == Integer.class) return cursor.getInt(index);
        if (type == long.class || type == Long.class) return cursor.getLong(index);
        if (type == float.class || type == Float.class) return cursor.getFloat(index);
        if (type == double.class || type == Double.class) return cursor.getDouble(index);
        if (type == boolean.class || type == Boolean.class) return cursor.getInt(index) != 0;
        if (type == String.class) return cursor.getString(index);
        return null;
    }

    private static Object defaultPrimitive(Class<?> type) {
        if (type == int.class || type == Integer.class) return 0;
        if (type == long.class || type == Long.class) return 0L;
        if (type == float.class || type == Float.class) return 0f;
        if (type == double.class || type == Double.class) return 0d;
        if (type == boolean.class || type == Boolean.class) return false;
        return null;
    }

    private static void assignNumeric(Field field, Object entity, long value) throws IllegalAccessException {
        Class<?> type = field.getType();
        if (type == long.class || type == Long.class) {
            field.set(entity, value);
        } else if (type == int.class || type == Integer.class) {
            field.set(entity, (int) value);
        }
    }

    private static Class<?> rawClassOf(Type type) {
        if (type instanceof Class) return (Class<?>) type;
        if (type instanceof ParameterizedType) return (Class<?>) ((ParameterizedType) type).getRawType();
        return Object.class;
    }

    private static int toSqliteConflict(int peConflict) {
        if (peConflict == ConflictStrategy.REPLACE) return SQLiteDatabase.CONFLICT_REPLACE;
        if (peConflict == ConflictStrategy.IGNORE) return SQLiteDatabase.CONFLICT_IGNORE;
        return SQLiteDatabase.CONFLICT_ABORT;
    }
}
