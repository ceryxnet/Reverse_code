package com.enterprise.discovery.parser.java.db2;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public final class Db2CatalogReader {
    private final DataSource dataSource;

    public Db2CatalogReader(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public List<Db2ObjectArtifact> readCatalog() throws SQLException {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        readTables(objects);
        readViews(objects);
        readAliases(objects);
        readRoutines(objects);
        readTriggers(objects);
        readIndexes(objects);
        return objects;
    }

    private void readTables(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT TABSCHEMA, TABNAME FROM SYSCAT.TABLES "
                             + "WHERE TYPE IN ('T','N') FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("TABSCHEMA");
                String name = result.getString("TABNAME");
                objects.add(new Db2ObjectArtifact("SYSCAT.TABLES", "TABLE",
                        schema, name, "", readColumns(connection, schema, name),
                        List.of(), sha256CatalogObject("TABLE", schema, name)));
            }
        }
    }

    private void readViews(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT VIEWSCHEMA, VIEWNAME, TEXT FROM SYSCAT.VIEWS "
                             + "FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("VIEWSCHEMA");
                String name = result.getString("VIEWNAME");
                objects.add(new Db2ObjectArtifact("SYSCAT.VIEWS", "VIEW",
                        schema, name, result.getString("TEXT"), List.of(),
                        List.of(), sha256CatalogObject("VIEW", schema, name)));
            }
        }
    }

    private void readAliases(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT TABSCHEMA, TABNAME, BASE_TABSCHEMA, BASE_TABNAME "
                             + "FROM SYSCAT.TABLES WHERE TYPE='A' "
                             + "FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("TABSCHEMA");
                String name = result.getString("TABNAME");
                String base = result.getString("BASE_TABSCHEMA") + "."
                        + result.getString("BASE_TABNAME");
                objects.add(new Db2ObjectArtifact("SYSCAT.TABLES", "ALIAS",
                        schema, name, base, List.of(), List.of(base),
                        sha256CatalogObject("ALIAS", schema, name)));
            }
        }
    }

    private void readRoutines(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT ROUTINESCHEMA, ROUTINENAME, ROUTINETYPE, TEXT "
                             + "FROM SYSCAT.ROUTINES "
                             + "FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String kind = "F".equals(result.getString("ROUTINETYPE"))
                        ? "FUNCTION" : "PROCEDURE";
                String schema = result.getString("ROUTINESCHEMA");
                String name = result.getString("ROUTINENAME");
                objects.add(new Db2ObjectArtifact("SYSCAT.ROUTINES", kind,
                        schema, name, result.getString("TEXT"), List.of(), List.of(),
                        sha256CatalogObject(kind, schema, name)));
            }
        }
    }

    private void readTriggers(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT TRIGSCHEMA, TRIGNAME, TEXT FROM SYSCAT.TRIGGERS "
                             + "FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("TRIGSCHEMA");
                String name = result.getString("TRIGNAME");
                objects.add(new Db2ObjectArtifact("SYSCAT.TRIGGERS", "TRIGGER",
                        schema, name, result.getString("TEXT"), List.of(), List.of(),
                        sha256CatalogObject("TRIGGER", schema, name)));
            }
        }
    }

    private void readIndexes(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT INDSCHEMA, INDNAME, TABSCHEMA, TABNAME, UNIQUERULE "
                             + "FROM SYSCAT.INDEXES "
                             + "FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("INDSCHEMA");
                String name = result.getString("INDNAME");
                String table = result.getString("TABSCHEMA") + "."
                        + result.getString("TABNAME");
                objects.add(new Db2ObjectArtifact("SYSCAT.INDEXES", "INDEX",
                        schema, name, "UNIQUE=" + "U".equals(result.getString("UNIQUERULE")),
                        List.of(), List.of(table),
                        sha256CatalogObject("INDEX", schema, name)));
            }
        }
    }

    private List<Db2ColumnArtifact> readColumns(Connection connection,
                                                 String schema,
                                                 String table) throws SQLException {
        List<Db2ColumnArtifact> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COLNAME, TYPENAME, NULLS, DEFAULT, KEYSEQ "
                        + "FROM SYSCAT.COLUMNS "
                        + "WHERE TABSCHEMA=? AND TABNAME=? "
                        + "ORDER BY COLNO FETCH FIRST 10000 ROWS ONLY WITH UR")) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    columns.add(new Db2ColumnArtifact(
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

    private static String sha256CatalogObject(String kind, String schema, String name) {
        return com.enterprise.discovery.common.checkpoint.Sha256.hash(
                kind + "|" + schema + "|" + name);
    }
}
