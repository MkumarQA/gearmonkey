package tests;

import com.gearmonkey.db.DBValidation;
import org.testng.Assert;
import org.testng.annotations.Test;

public class DBValidationTest {

    @Test
    public void checkMobileNumberExists() throws Exception {

        DBValidation db = new DBValidation();

        String mobileNumber = "9876501234"; // replace with a real QA test number

        boolean exists = db.isMobileNumberExists(mobileNumber);

        System.out.println("Mobile Number Exists: " + exists);

        Assert.assertTrue(exists, "Mobile number should exist in DB: " + mobileNumber);
    }

    @Test
    public void checkUnknownMobileNumberDoesNotExist() throws Exception {

        DBValidation db = new DBValidation();

        Assert.assertFalse(db.isMobileNumberExists("0000000000"),
                "Unknown number should not exist in DB");
    }
}
