package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/**
 * A scripted JDBC layer for tests that must run without a PostgreSQL server. It answers every query from a
 * function of the SQL text and records what was run, so a test can assert both the result and the role,
 * timeout and transaction handling around it. It checks the Java code, not the SQL: the SQL itself is run
 * against a real PostgreSQL by the tests that need {@code PG_SEARCH_INTEGRATION=true}.
 */
public final class FakeJdbc {

    /** Rows for a query, as lists of column values. Return an empty list for "no rows". */
    @FunctionalInterface
    public interface Responder {
        List<List<Object>> rows(String sql, List<Object> args) throws SQLException;
    }

    /** Every SQL text run through this database, in order: plain statements and prepared queries. */
    public final List<String> statements = new ArrayList<>();
    /** Connection-level calls, in order: {@code readOnly=true}, {@code isolation=4}, {@code commit}, {@code rollback}... */
    public final List<String> connectionCalls = new ArrayList<>();
    /** SQL fragments that fail when run, mapped to the SQLSTATE of the failure. */
    public final Map<String, String> failures = new LinkedHashMap<>();
    /** When set, getConnection() itself fails with this SQLSTATE. */
    public String connectFailure;
    /** When true, rollback() fails, as it does on a broken connection. */
    public boolean rollbackFails;
    public int connectionsOpened;

    /** A row of column values. */
    public static List<Object> row(Object... columns) {
        return Arrays.asList(columns);
    }

    /** A {@link java.sql.Array} of text values, as a text[] column or createArrayOf("text", ...) would give. */
    public static Array texts(String... values) {
        return array(values);
    }

    /** A {@link java.sql.Array} of participant ordinals, as an integer[] column would give. */
    public static Array ordinals(int... values) {
        return array(Arrays.stream(values).boxed().toArray(Integer[]::new));
    }

    public static Array array(Object[] values) {
        return (Array) Proxy.newProxyInstance(FakeJdbc.class.getClassLoader(), new Class<?>[] {Array.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getArray" -> values;
                    case "toString" -> Arrays.toString(values);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> defaultValue(method.getReturnType());
                });
    }

    public DataSource dataSource(Responder responder) {
        return (DataSource) Proxy.newProxyInstance(FakeJdbc.class.getClassLoader(), new Class<?>[] {DataSource.class},
                handler(method -> {
                    if (!method.equals("getConnection")) return null;
                    if (connectFailure != null) throw new SQLException("connection refused", connectFailure);
                    connectionsOpened++;
                    return connection(responder);
                }));
    }

    private Connection connection(Responder responder) {
        return proxy(Connection.class, (method, args) -> switch (method) {
            case "createStatement" -> statement(responder);
            case "prepareStatement" -> preparedStatement(responder, (String) args[0]);
            case "createArrayOf" -> array((Object[]) args[1]);
            case "setReadOnly" -> record("readOnly=" + args[0]);
            case "setTransactionIsolation" -> record("isolation=" + args[0]);
            case "setAutoCommit" -> record("autoCommit=" + args[0]);
            case "commit" -> record("commit");
            case "rollback" -> {
                record("rollback");
                if (rollbackFails) throw new SQLException("rollback failed", "08003");
                yield null;
            }
            case "close" -> record("close");
            default -> null;
        });
    }

    private Statement statement(Responder responder) {
        return proxy(Statement.class, (method, args) -> switch (method) {
            case "execute" -> {
                run((String) args[0]);
                yield false;
            }
            case "executeQuery" -> {
                run((String) args[0]);
                yield resultSet(responder.rows((String) args[0], List.of()));
            }
            default -> null;
        });
    }

    private PreparedStatement preparedStatement(Responder responder, String sql) {
        Map<Integer, Object> parameters = new LinkedHashMap<>();
        return proxy(PreparedStatement.class, (method, args) -> switch (method) {
            case "setObject" -> parameters.put((Integer) args[0], args[1]);
            case "setQueryTimeout" -> record("queryTimeout=" + args[0]);
            case "executeQuery" -> {
                run(sql);
                yield resultSet(responder.rows(sql, new ArrayList<>(parameters.values())));
            }
            default -> null;
        });
    }

    private ResultSet resultSet(List<List<Object>> rows) {
        int[] position = {-1};
        boolean[] lastWasNull = {false};
        return proxy(ResultSet.class, (method, args) -> {
            boolean columnRead = args != null && args.length == 1 && args[0] instanceof Integer;
            Object value = columnRead && position[0] >= 0 && position[0] < rows.size()
                    ? rows.get(position[0]).get((Integer) args[0] - 1) : null;
            if (columnRead) lastWasNull[0] = value == null;
            return switch (method) {
                case "next" -> ++position[0] < rows.size();
                case "getString" -> value == null ? null : value.toString();
                case "getObject" -> value;
                case "getArray" -> value;
                case "getBigDecimal" -> value == null ? null : new java.math.BigDecimal(value.toString());
                case "getInt" -> value == null ? 0 : ((Number) value).intValue();
                case "getLong" -> value == null ? 0L : ((Number) value).longValue();
                case "getBoolean" -> value != null && (Boolean) value;
                case "wasNull" -> lastWasNull[0];
                case "getMetaData" -> proxy(ResultSetMetaData.class, (m, a) ->
                        m.equals("getColumnCount") ? (rows.isEmpty() ? 0 : rows.get(0).size()) : null);
                default -> null;
            };
        });
    }

    private void run(String sql) throws SQLException {
        statements.add(sql);
        for (var failure : failures.entrySet()) {
            if (sql.contains(failure.getKey())) throw new SQLException("simulated failure", failure.getValue());
        }
    }

    private Object record(String call) {
        connectionCalls.add(call);
        return null;
    }

    @FunctionalInterface
    private interface Call {
        Object answer(String method, Object[] args) throws Throwable;
    }

    @FunctionalInterface
    private interface DataSourceCall {
        Object answer(String method) throws Throwable;
    }

    private static InvocationHandler handler(DataSourceCall call) {
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "toString": return "FakeJdbc DataSource";
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                default:
                    Object answer = call.answer(method.getName());
                    return answer != null ? answer : defaultValue(method.getReturnType());
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Call call) {
        return (T) Proxy.newProxyInstance(FakeJdbc.class.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "toString": return type.getSimpleName() + " (FakeJdbc)";
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "isClosed": return false;
                        case "unwrap": return proxy;
                        case "isWrapperFor": return true;
                        default:
                            Object answer = call.answer(method.getName(), args);
                            return answer != null ? answer : defaultValue(method.getReturnType());
                    }
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        return null;
    }
}
