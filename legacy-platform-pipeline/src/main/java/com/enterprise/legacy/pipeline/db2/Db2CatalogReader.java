package com.enterprise.legacy.pipeline.db2;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public final class Db2CatalogReader {
    private Db2CatalogReader() {
    }

    public static List<Db2ObjectFact> readCatalog(Connection connection) throws SQLException {
        List<Db2ObjectFact> objects = new ArrayList<>();
        readTables(connection, objects);
        readViews(connection, objects);
        readAliases(connection, objects);
        readRoutines(connection, objects);
        readTriggers(connection, objects);
        readIndexes(connection, objects);
        return objects;
    }

    private static void readTables(Connection connection, List<Db2ObjectFact> objects)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT TABSCHEMA, TABNAME, TYPE FROM SYSCAT.TABLES "
                        + "WHERE TYPE IN ('T','N') ORDER BY TABSCHEMA, TABNAME");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("TABSCHEMA");
                String name = result.getString("TABNAME");
                objects.add(new Db2ObjectFact("SYSCAT.TABLES", "TABLE",
                        schema, name, "", readColumns(connection, schema, name), List.of()));
            }
        }
    }

    private static void readViews(Connection connection, List<Db2ObjectFact> objects)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT VIEWSCHEMA, VIEWNAME, TEXT FROM SYSCAT.VIEWS "
                        + "ORDER BY VIEWSCHEMA, VIEWNAME");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                objects.add(new Db2ObjectFact("SYSCAT.VIEWS", "VIEW",
                        result.getString("VIEWSCHEMA"), result.getString("VIEWNAME"),
                        result.getString("TEXT"), List.of(), List.of()));
            }
        }
    }

    private static void readAliases(Connection connection, List<Db2ObjectFact> objects)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT TABSCHEMA, TABNAME, BASE_TABSCHEMA, BASE_TABNAME "
                        + "FROM SYSCAT.TABLES WHERE TYPE='A' "
                        + "ORDER BY TABSCHEMA, TABNAME");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String base = result.getString("BASE_TABSCHEMA")
                        + "." + result.getString("BASE_TABNAME");
                objects.add(new Db2ObjectFact("SYSCAT.TABLES", "ALIAS",
                        result.getString("TABSCHEMA"), result.getString("TABNAME"),
                        base, List.of(), List.of(base)));
            }
        }
    }

    private static void readRoutines(Connection connection, List<Db2ObjectFact> objects)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT ROUTINESCHEMA, ROUTINENAME, ROUTINETYPE, TEXT "
                        + "FROM SYSCAT.ROUTINES "
                        + "ORDER BY ROUTINESCHEMA, ROUTINENAME");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String kind = "F".equals(result.getString("ROUTINETYPE"))
                        ? "FUNCTION" : "PROCEDURE";
                objects.add(new Db2ObjectFact("SYSCAT.ROUTINES", kind,
                        result.getString("ROUTINESCHEMA"), result.getString("ROUTINENAME"),
                        result.getString("TEXT"), List.of(), List.of()));
            }
        }
    }

    private static void readTriggers(Connection connection, List<Db2ObjectFact> objects)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT TRIGSCHEMA, TRIGNAME, TEXT FROM SYSCAT.TRIGGERS "
                        + "ORDER BY TRIGSCHEMA, TRIGNAME");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                objects.add(new Db2ObjectFact("SYSCAT.TRIGGERS", "TRIGGER",
                        result.getString("TRIGSCHEMA"), result.getString("TRIGNAME"),
                        result.getString("TEXT"), List.of(), List.of()));
            }
        }
    }

    private static void readIndexes(Connection connection, List<Db2ObjectFact> objects)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT INDSCHEMA, INDNAME, TABSCHEMA, TABNAME, UNIQUERULE "
                        + "FROM SYSCAT.INDEXES ORDER BY INDSCHEMA, INDNAME");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String table = result.getString("TABSCHEMA") + "." + result.getString("TABNAME");
                objects.add(new Db2ObjectFact("SYSCAT.INDEXES", "INDEX",
                        result.getString("INDSCHEMA"), result.getString("INDNAME"),
                        "UNIQUE=" + "U".equals(result.getString("UNIQUERULE")),
                        List.of(), List.of(table)));
            }
        }
    }

    private static List<Db2ColumnFact> readColumns(Connection connection,
                                                     String schema, String table)
            throws SQLException {
        List<Db2ColumnFact> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COLNAME, TYPENAME, NULLS, DEFAULT, KEYSEQ "
                        + "FROM SYSCAT.COLUMNS WHERE TABSCHEMA=? AND TABNAME=? "
                        + "ORDER BY COLNO");
             ) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    columns.add(new Db2ColumnFact(
                            result.getString("COLNAME"),
                            result.getString("TYPENAME"),
                            "Y".equalsIgnoreCase(result.getString("NULLS")),
                            result.getObject("KEYSEQ") != null,
                            result.getString("DEFAULT")));
                }
            }
        }
        return columns;
    }
}
