package com.enterprise.legacy.pipeline.discovery;

public enum SourceKind {
    JAVA,
    JSP,
    XML,
    SQL,
    DDL,
    EAR,
    WAR,
    JAR,
    OTHER;

    public boolean isText() {
        return this == JAVA || this == JSP || this == XML || this == SQL || this == DDL;
    }
}
