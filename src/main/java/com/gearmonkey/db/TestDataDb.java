package com.gearmonkey.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

public class TestDataDb {

    // Script 1: model scores (the "declare" line now takes the id as a parameter)
    private static final String MODEL_SCRIPT = """
            SET NOCOUNT ON;
            SET XACT_ABORT ON;
            declare @CustomerId bigint = ?

            insert into MLModelResult
                (CustomerID,Score,ModelType,Status,CommunicationLogID,InsertedBy,InsertedDate,Bin)
            select @CustomerId, 93,9,0,0,'QA', GETDATE(),9 --- new model

            insert into MLModelResult
                (CustomerID,Score,ModelType,Status,CommunicationLogID,InsertedBy,InsertedDate,Bin)
            select @CustomerId,977,3,0,0,'QA', GETDATE(),9 --- regular model
            """;

    // Script 2: CIBIL data (debug "select *" lines removed)
    private static final String CIBIL_SCRIPT = """
            SET NOCOUNT ON;
            SET XACT_ABORT ON;
            declare @customerid int = ?
            declare @CIBILRequestApplicationID int ,@CIBILRequestApplicantid int , @CIBILResponseApplicationDataid int , @CIBILResponseApplicantid int , @ScoreSegmentID int

            insert into CIBILDATABASE.DBO.CIBILRequestApplication
            values(15297.50,0,5,'reference','CIBIL',getdate())
            set @CIBILRequestApplicationID = @@IDENTITY

            insert into CIBILDATABASE.DBO.CIBILRequestApplicant
            values ('BNibD wY','ITsRU',NULL,'Main',@CIBILRequestApplicationID,@customerid,'1996-05-01 00:00:00.0000000','Male','CIBIL',getdate())
            set @CIBILRequestApplicantid = @@IDENTITY

            insert into CIBILDATABASE.DBO.CIBILResponseApplicationData
            select Amount,@CIBILRequestApplicantid,BranchReferenceNo,BusinessUnitId,CIBILPDFReport,CenterReferenceNo   ,CibilBureauFlag    ,ConsumerConsentForUIDAIAuthentication  ,DSTuNtcFlag    ,EnvironmentType    ,EnvironmentTypeId  ,GSTStateCode   ,IDVMemberCode  ,IDVPDFReport   ,IDVerificationFlag ,Income ,InputValReasonCodes    ,IsMFTUEF   ,MFIBureauFlag  ,MFIMemberCode  ,MFIPDFReport   ,Milestone  ,NTCProductType ,Purpose    ,RepaymentPeriodInMonths    ,SkipCPVPoliciesQDEFlag ,SkipCibilBureauFlag    ,SkipCreditRiskPoliciesFlag ,SkipDSTuIDVisionFlag   ,SkipDSTuNtcFlag    ,SkipDocVerificationFlag    ,SkipDsCrifIndFlag  ,SkipDsEverifyFlag  ,SkipEkycFlag   ,SkipIDVerificationFlag ,SkipIndiaInputQueueDdeFlag ,SkipIndiaInputQueueQdeFlag ,SkipMFICIRPuller   ,SkipMultiBureauFlag    ,SkipPreQDEFlag ,SkipQDEResultsQ    ,SkipQDEValidationQ ,SkipReferQueue ,SkipTuVerificationFlag ,SkipVelocityCheckFlag  ,SolutionSetId  ,[Start],[User],    InsertedBy  ,'2025-05-01'    ,MileStones
            ,@CIBILRequestApplicationID
            from CIBILDATABASE.DBO.CIBILResponseApplicationData where CIBILResponseApplicationDataID = 11055
            set @CIBILResponseApplicationDataid = @@identity

            insert into CIBILDATABASE.DBO.CIBILResponseApplicant (ApplicantFirstName,ApplicantLastName,ApplicantMiddleName,ApplicantType,CIBILResponseApplicationDataID,DateOfBirth,Gender,Insertedate,CustomerID)
            select ApplicantFirstName,ApplicantLastName,ApplicantMiddleName,ApplicantType,@CIBILResponseApplicationDataID,DateOfBirth,Gender,Insertedate,@CustomerID from CIBILDATABASE.DBO.CIBILResponseApplicant where CIBILResponseApplicantID= 20
            set @CIBILResponseApplicantid = @@identity

            insert into CIBILDatabase.dbo.CreditReport_ScoreSegment
            select @CIBILResponseApplicantid,10,'000-1',22,10,getdate(),'CIBILTUERS',NULL,getdate(),NULL,0,NULL,0,NULL,0,NULL,0,NULL,0,NULL,0
            set @ScoreSegmentID = @@identity
            """;

    // customerID from customerphone (retries: the row may appear a moment after OTP confirm)
    public static long getCustomerId(String phone) throws Exception {
        String query = "SELECT TOP 1 customerID FROM customerphone WHERE phonenumber = ?";
        for (int i = 0; i < 15; i++) {
            try (Connection c = DBConnection.getConnection();
                 PreparedStatement ps = c.prepareStatement(query)) {
                ps.setString(1, phone);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getLong(1);
                    }
                }
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("No customerID found in customerphone for " + phone);
    }

    // Runs both scripts in ONE transaction: all succeed or nothing is saved
    public static long insertAll(String phone) throws Exception {
        long customerId = getCustomerId(phone);
        System.out.println("CustomerID for " + phone + " = " + customerId);

        try (Connection c = DBConnection.getConnection()) {
            c.setAutoCommit(false);
            try {
                runScript(c, MODEL_SCRIPT, customerId);
                runScript(c, CIBIL_SCRIPT, customerId);
                c.commit();
                System.out.println("Test data inserted for CustomerID " + customerId);
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
        return customerId;
    }

    private static void runScript(Connection c, String sql, long customerId) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, customerId);
            boolean hasResult = ps.execute();
            // Drain everything so an error in a later statement is not missed
            while (hasResult || ps.getUpdateCount() != -1) {
                hasResult = ps.getMoreResults();
            }
        }
    }
}