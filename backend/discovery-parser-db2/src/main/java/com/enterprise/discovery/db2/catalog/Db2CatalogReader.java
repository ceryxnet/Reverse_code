package com.enterprise.discovery.db2.catalog;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.enterprise.discovery.db2.model.Db2ColumnArtifact;
import com.enterprise.discovery.db2.model.Db2ObjectArtifact;
import com.enterprise.discovery.db2.model.Db2ParameterArtifact;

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
        readIndexes(objects);
        readTriggers(objects);
        readRoutines(objects);
        readPackages(objects);
        return objects;
    }

    private void readTables(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT TABSCHEMA, TABNAME, TYPE FROM SYSCAT.TABLES "
                             + "WHERE TYPE IN ('T','N') FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("TABSCHEMA");
                String name = result.getString("TABNAME");
                objects.add(new Db2ObjectArtifact(
                        "TABLE", schema, name, "SYSCAT.TABLES", "",
                        readColumns(connection, schema, name),
                        readReferences(connection, schema, name),
                        List.of(),
                        Sha256.hash("TABLE|" + schema + "|" + name)));
            }
        }
    }

    private List<Db2ColumnArtifact> readColumns(Connection connection,
                                                 String schema,
                                                 String table) throws SQLException {
        List<Db2ColumnArtifact> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT C.COLNAME, C.TYPENAME, C.NULLS, C.DEFAULT, "
                        + "K.COLNAME AS KEYCOL "
                        + "FROM SYSCAT.COLUMNS C "
                        + "LEFT JOIN SYSCAT.KEYCOLUSE K "
                        + "ON K.TABSCHEMA=C.TABSCHEMA AND K.TABNAME=C.TABNAME "
                        + "AND K.COLNAME=C.COLNAME "
                        + "WHERE C.TABSCHEMA=? AND C.TABNAME=? "
                        + "ORDER BY C.COLNO FETCH FIRST 10000 ROWS ONLY WITH UR")) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    columns.add(new Db2ColumnArtifact(
                            result.getString("COLNAME"),
                            result.getString("TYPENAME"),
                            "Y".equalsIgnoreCase(result.getString("NULLS")),
                            result.getString("KEYCOL") != null,
                            false, "", "",
                            result.getString("DEFAULT")));
                }
            }
        }
        return columns;
    }

    private List<String> readReferences(Connection connection,
                                        String schema,
                                        String table) throws SQLException {
        List<String> references = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT REFTABSCHEMA, REFTABNAME, COLNAME "
                        + "FROM SYSCAT.REFERENCES "
                        + "WHERE TABSCHEMA=? AND TABNAME=? "
                        + "FETCH FIRST 10000 ROWS ONLY WITH UR")) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    references.add(result.getString("REFTABSCHEMA") + "."
                            + result.getString("REFTABNAME") + "."
                            + result.getString("COLNAME"));
                }
            }
        }
        return references;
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
                objects.add(new Db2ObjectArtifact("VIEW", schema, name,
                        "SYSCAT.VIEWS", result.getString("TEXT"), List.of(),
                        List.of(), List.of(),
                        Sha256.hash("VIEW|" + schema + "|" + name)));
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
                objects.add(new Db2ObjectArtifact("ALIAS", schema, name,
                        "SYSCAT.TABLES", base, List.of(), List.of(base),
                        List.of(), Sha256.hash("ALIAS|" + schema + "|" + name)));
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
                objects.add(new Db2ObjectArtifact("INDEX", schema, name,
                        "SYSCAT.INDEXES", "UNIQUE="
                        + "U".equals(result.getString("UNIQUERULE")),
                        List.of(), List.of(table), List.of(),
                        Sha256.hash("INDEX|" + schema + "|" + name)));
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
                objects.add(new Db2ObjectArtifact("TRIGGER", schema, name,
                        "SYSCAT.TRIGGERS", result.getString("TEXT"), List.of(),
                        List.of(), List.of(),
                        Sha256.hash("TRIGGER|" + schema + "|" + name)));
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
                objects.add(new Db2ObjectArtifact(kind, schema, name,
                        "SYSCAT.ROUTINES", result.getString("TEXT"), List.of(),
                        List.of(), readRoutineParameters(connection, schema, name),
                        Sha256.hash(kind + "|" + schema + "|" + name)));
            }
        }
    }

    private List<Db2ParameterArtifact> readRoutineParameters(Connection connection,
                                                              String schema,
                                                              String routine)
            throws SQLException {
        List<Db2ParameterArtifact> parameters = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT PARMNAME, TYPENAME, ROWTYPE "
                        + "FROM SYSCAT.ROUTINEPARMS "
                        + "WHERE ROUTINESCHEMA=? AND ROUTINENAME=? "
                        + "FETCH FIRST 1000 ROWS ONLY WITH UR")) {
            statement.setString(1, schema);
            statement.setString(2, routine);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    parameters.add(new Db2ParameterArtifact(
                            result.getString("ROWTYPE"),
                            result.getString("PARMNAME"),
                            result.getString("TYPENAME")));
                }
            }
        }
        return parameters;
    }

    private void readPackages(List<Db2ObjectArtifact> objects) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT PKGSCHEMA, PKGNAME FROM SYSCAT.PACKAGES "
                             + "FETCH FIRST 10000 ROWS ONLY WITH UR");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                String schema = result.getString("PKGSCHEMA");
                String name = result.getString("PKGNAME");
                objects.add(new Db2ObjectArtifact("PACKAGE", schema, name,
                        "SYSCAT.PACKAGES", "", List.of(), List.of(), List.of(),
                        Sha256.hash("PACKAGE|" + schema + "|" + name)));
            }
        }
    }
}
