package com.gearmonkey.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

public class DBValidation {

    public boolean isMobileNumberExists(String mobileNumber) throws Exception {

        String query = "SELECT TOP 1 1 FROM customerphone WHERE phonenumber = ?";

        try (Connection connection = DBConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(query)) {

            ps.setString(1, mobileNumber);

            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }
    public static boolean isCanariFiStatus80(long customerId) throws java.sql.SQLException {
    String sql = "SELECT COUNT(*) FROM CanariFi WHERE CustomerID = ? AND CanariFiStatus = 80";
    try (java.sql.Connection con = DBConnection.getConnection();
         java.sql.PreparedStatement ps = con.prepareStatement(sql)) {
        ps.setLong(1, customerId);
        try (java.sql.ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getInt(1) > 0;
        }
    }
}
}