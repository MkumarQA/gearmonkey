package tests;

import com.gearmonkey.db.DBConnection;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import org.testng.Assert;
import org.testng.annotations.Test;

public class DBConnectionTest {

    @Test
    public void verifyDatabaseConnection() throws Exception {

        try (Connection connection = DBConnection.getConnection()) {

            System.out.println("DATABASE CONNECTION SUCCESSFUL");

            String query = "select * from MLModelResult where customerID=2019232";

            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(query)) {

                Assert.assertTrue(result.next(), "No row returned for customerID 2019232");
                System.out.println("Connected Database: " + connection.getCatalog());
                  Assert.assertEquals(connection.getCatalog(), "VivifiQA");
            }
        }
    }
}