package com.gearmonkey.db;

import com.gearmonkey.utils.Env;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class DBConnection {


    public static Connection getConnection() throws SQLException {
        return DriverManager.getConnection(Env.get("DB_URL"), Env.get("DB_USER"), Env.get("DB_PASSWORD"));
    }
}