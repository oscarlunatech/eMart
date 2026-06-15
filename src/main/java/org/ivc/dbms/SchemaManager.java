package org.ivc.dbms;

import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Properties;

import oracle.jdbc.OracleConnection;
import oracle.jdbc.pool.OracleDataSource;

public class SchemaManager {

    static final String EMART_WALLET  = Paths.get("Wallet_emart").toAbsolutePath().toString().replace('\\', '/');
    static final String EMART_URL     = "jdbc:oracle:thin:@emart_low?TNS_ADMIN=" + EMART_WALLET;
    static final String EMART_USER    = "ADMIN";
    static final String EMART_PASS    = "xxxxx";

    static final String EDEPOT_WALLET = Paths.get("Wallet_edepot").toAbsolutePath().toString().replace('\\', '/');
    static final String EDEPOT_URL    = "jdbc:oracle:thin:@edepot_low?TNS_ADMIN=" + EDEPOT_WALLET;
    static final String EDEPOT_USER   = "ADMIN";
    static final String EDEPOT_PASS   = "xxxxx";

    public static void main(String[] args) {
        resetEmart();
        resetEdepot();
        System.out.println("\nAll schema resets complete.");
    }

    // ─── eMART ───────────────────────────────────────────────────────────────

    private static void resetEmart() {
        System.out.println("=== eMART Schema Reset ===");
        System.out.println("Wallet: " + EMART_WALLET);
        try {
            Properties info = new Properties();
            info.put(OracleConnection.CONNECTION_PROPERTY_USER_NAME, EMART_USER);
            info.put(OracleConnection.CONNECTION_PROPERTY_PASSWORD, EMART_PASS);
            OracleDataSource ods = new OracleDataSource();
            ods.setURL(EMART_URL);
            ods.setConnectionProperties(info);

            try (Connection conn = ods.getConnection(); Statement stmt = conn.createStatement()) {
                System.out.println("Connected to eMART.");

                // Teardown (reverse dependency order)
                dropTable(stmt, "Store_Policy");
                dropTable(stmt, "Cart_Item");
                dropTable(stmt, "Contains");
                dropTable(stmt, "Customer_Order");
                dropTable(stmt, "Compatibility");
                dropTable(stmt, "Product_Attribute");
                dropTable(stmt, "Customer");
                dropTable(stmt, "Catalog");
                dropSequence(stmt, "order_seq");
                dropSequence(stmt, "cust_seq");

                // Sequences
                stmt.execute("CREATE SEQUENCE cust_seq START WITH 1 INCREMENT BY 1");
                stmt.execute("CREATE SEQUENCE order_seq START WITH 10000 INCREMENT BY 1");

                // Tables
                stmt.execute(
                    "CREATE TABLE Catalog (" +
                    "Stock_Number VARCHAR2(7) PRIMARY KEY, " +
                    "Category VARCHAR2(20), " +
                    "Manufacturer VARCHAR2(20), " +
                    "Model_Number VARCHAR2(20), " +
                    "Warranty NUMBER, " +
                    "Price NUMBER(10,2) CHECK (Price >= 0), " +
                    "CONSTRAINT chk_stock_format CHECK (REGEXP_LIKE(Stock_Number, '^[A-Z]{2}[0-9]{5}$'))" +
                    ")"
                );
                System.out.println("Created table: Catalog");

                stmt.execute(
                    "CREATE TABLE Customer (" +
                    "Customer_Identifier VARCHAR2(20) PRIMARY KEY, " +
                    "Password VARCHAR2(20), " +
                    "Name VARCHAR2(20), " +
                    "Email VARCHAR2(20), " +
                    "Address VARCHAR2(60), " +
                    "Status VARCHAR2(6) CHECK (Status IN ('Gold', 'Silver', 'Green', 'New')), " +
                    "Manager NUMBER(1) NOT NULL CHECK (Manager IN (0, 1))" +
                    ")"
                );
                System.out.println("Created table: Customer");

                stmt.execute(
                    "CREATE TABLE Product_Attribute (" +
                    "Stock_Number VARCHAR2(7), " +
                    "Attribute_Name VARCHAR2(20), " +
                    "Attribute_Value VARCHAR2(20), " +
                    "PRIMARY KEY (Stock_Number, Attribute_Name), " +
                    "FOREIGN KEY (Stock_Number) REFERENCES Catalog(Stock_Number) ON DELETE CASCADE" +
                    ")"
                );
                System.out.println("Created table: Product_Attribute");

                stmt.execute(
                    "CREATE TABLE Compatibility (" +
                    "Replaced_Stock_Number VARCHAR2(7), " +
                    "Substitute_Stock_Number VARCHAR2(7), " +
                    "PRIMARY KEY (Replaced_Stock_Number, Substitute_Stock_Number), " +
                    "FOREIGN KEY (Replaced_Stock_Number) REFERENCES Catalog(Stock_Number) ON DELETE CASCADE, " +
                    "FOREIGN KEY (Substitute_Stock_Number) REFERENCES Catalog(Stock_Number) ON DELETE CASCADE" +
                    ")"
                );
                System.out.println("Created table: Compatibility");

                stmt.execute(
                    "CREATE TABLE Customer_Order (" +
                    "Order_Number VARCHAR2(20) PRIMARY KEY, " +
                    "Order_Timestamp TIMESTAMP, " +
                    "Customer_Identifier VARCHAR2(20) NOT NULL, " +
                    "Shipping_Fee NUMBER(10,2) DEFAULT 0 CHECK (Shipping_Fee >= 0), " +
                    "FOREIGN KEY (Customer_Identifier) REFERENCES Customer(Customer_Identifier)" +
                    ")"
                );
                System.out.println("Created table: Customer_Order");

                stmt.execute(
                    "CREATE TABLE Contains (" +
                    "Order_Number VARCHAR2(20), " +
                    "Stock_Number VARCHAR2(7), " +
                    "Quantity NUMBER CHECK (Quantity > 0), " +
                    "Sold_Price NUMBER(10,2) CHECK (Sold_Price >= 0), " +
                    "PRIMARY KEY (Order_Number, Stock_Number), " +
                    "FOREIGN KEY (Order_Number) REFERENCES Customer_Order(Order_Number) ON DELETE CASCADE, " +
                    "FOREIGN KEY (Stock_Number) REFERENCES Catalog(Stock_Number)" +
                    ")"
                );
                System.out.println("Created table: Contains");

                stmt.execute(
                    "CREATE TABLE Cart_Item (" +
                    "Customer_Identifier VARCHAR2(20), " +
                    "Stock_Number VARCHAR2(7), " +
                    "Quantity NUMBER CHECK (Quantity > 0), " +
                    "PRIMARY KEY (Customer_Identifier, Stock_Number), " +
                    "FOREIGN KEY (Customer_Identifier) REFERENCES Customer(Customer_Identifier) ON DELETE CASCADE, " +
                    "FOREIGN KEY (Stock_Number) REFERENCES Catalog(Stock_Number) ON DELETE CASCADE" +
                    ")"
                );
                System.out.println("Created table: Cart_Item");

                stmt.execute(
                    "CREATE TABLE Store_Policy (" +
                    "Policy_ID NUMBER PRIMARY KEY, " +
                    "Gold_Discount NUMBER(5,2) CHECK (Gold_Discount BETWEEN 0 AND 100), " +
                    "Silver_Discount NUMBER(5,2) CHECK (Silver_Discount BETWEEN 0 AND 100), " +
                    "Green_Discount NUMBER(5,2) CHECK (Green_Discount BETWEEN 0 AND 100), " +
                    "New_Discount NUMBER(5,2) CHECK (New_Discount BETWEEN 0 AND 100), " +
                    "Gold_Shipping NUMBER(5,2), " +
                    "Silver_Shipping NUMBER(5,2), " +
                    "Green_Shipping NUMBER(5,2), " +
                    "New_Shipping NUMBER(5,2), " +
                    "Free_Shipping_Threshold NUMBER(10,2), " +
                    "Tax NUMBER(5,2)" +
                    ")"
                );
                System.out.println("Created table: Store_Policy");

                // ── Store Policy (10% Gold/New discount, 5% Silver, $100 free-ship threshold) ──
                stmt.execute(
                    "INSERT INTO Store_Policy VALUES " +
                    "(1, 10.00, 5.00, 0.00, 10.00, 10.00, 10.00, 10.00, 0.00, 100.00, 0.00)"
                );

                // ── Catalog ──────────────────────────────────────────────────────────────────
                stmt.execute("INSERT INTO Catalog VALUES ('AA00101', 'Laptop',   'HP',        'A6111', 12, 1630.00)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00201', 'Desktop',  'Dell',      'B420',  12,  239.00)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00202', 'Desktop',  'eMachines', 'C3958', 12,  369.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00301', 'Monitor',  'Envision',  'D720',  36,   69.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00302', 'Monitor',  'Samsung',   'E712',  36,  279.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00401', 'Software', 'Symantec',  'F2005', 60,   19.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00402', 'Software', 'McAfee',    'G2005', 60,   19.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00403', 'Software', 'Oracle',    'H26',   12,   29.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00501', 'Printer',  'HP',        'J1320', 12,  299.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00601', 'Camera',   'HP',        'K435',   3,  119.99)");
                stmt.execute("INSERT INTO Catalog VALUES ('AA00602', 'Camera',   'Canon',     'L738',   1,  329.99)");

                // ── Product Attributes ────────────────────────────────────────────────────────
                // AA00101 HP Laptop
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00101', 'Processor speed', '3.33Ghz')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00101', 'Ram size',        '512 Mb')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00101', 'Hard disk size',  '100Gb')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00101', 'Display Size',    '17\"')");
                // AA00201 Dell Desktop
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00201', 'Processor speed', '2.53Ghz')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00201', 'Ram size',        '256 Mb')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00201', 'Hard disk size',  '80Gb')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00201', 'OS',              'none')");
                // AA00202 eMachines Desktop
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00202', 'Processor speed', '2.9Ghz')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00202', 'Ram size',        '512 Mb')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00202', 'Hard disk size',  '80Gb')");
                // AA00301 Envision Monitor
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00301', 'Size',   '17\"')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00301', 'Weight', '25 lb.')");
                // AA00302 Samsung Monitor
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00302', 'Size',   '17\"')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00302', 'Weight', '9.6 lb.')");
                // AA00401 Symantec Software
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00401', 'Required disk size', '128 MB')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00401', 'Required RAM size',  '64 MB')");
                // AA00402 McAfee Software
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00402', 'Required disk size', '128 MB')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00402', 'Required RAM size',  '64 MB')");
                // AA00403 Oracle Software
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00403', 'Required disk size', '1 GB')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00403', 'Required RAM size',  '128 MB')");
                // AA00501 HP Printer
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00501', 'Resolution',    '1200 dpi')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00501', 'Sheet capacity','500')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00501', 'Weight',        '.4 lb')");
                // AA00601 HP Camera
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00601', 'Resolution', '3.1 Mp')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00601', 'Max zoom',   '5 times')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00601', 'Weight',     '24.7 lb')");
                // AA00602 Canon Camera
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00602', 'Resolution', '3.1 Mp')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00602', 'Max zoom',   '5 times')");
                stmt.execute("INSERT INTO Product_Attribute VALUES ('AA00602', 'Weight',     '24.7 lb')");

                // ── Compatibility (directly from SampleData.xlsx) ────────────────────────────
                // AA00301 Envision Monitor — compatible with Dell and eMachines desktops
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00301', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00301', 'AA00202')");
                // AA00302 Samsung Monitor — compatible with Dell and eMachines desktops
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00302', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00302', 'AA00202')");
                // AA00401 Symantec Software — compatible with HP Laptop, Dell, and eMachines
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00401', 'AA00101')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00401', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00401', 'AA00202')");
                // AA00402 McAfee Software — compatible with HP Laptop, Dell, and eMachines
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00402', 'AA00101')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00402', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00402', 'AA00202')");
                // AA00403 Oracle Software — compatible with HP Laptop, Dell, and eMachines
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00403', 'AA00101')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00403', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00403', 'AA00202')");
                // AA00501 HP Printer — compatible with Dell and eMachines desktops
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00501', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00501', 'AA00202')");
                // AA00601 HP Camera — compatible with Dell and eMachines desktops
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00601', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00601', 'AA00202')");
                // AA00602 Canon Camera — compatible with Dell and eMachines desktops
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00602', 'AA00201')");
                stmt.execute("INSERT INTO Compatibility VALUES ('AA00602', 'AA00202')");

                // ── Customers ─────────────────────────────────────────────────────────────────
                stmt.execute("INSERT INTO Customer VALUES ('Lkim',     'Lkim',     'Linda Kim',    'lkim@cs',     '45 Oak Ave, Santa Barbara, CA 93101',   'Gold', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Djones',   'Djones',   'Derek Jones',  'djones@cs',   '88 Pine St, Goleta, CA 93117',          'Silver', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Mramirez', 'Mramirez', 'Maria Ramirez','mramirez@cs', '12 Maple Rd, Carpinteria, CA 93013',    'New', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Tpatel',   'Tpatel',   'Tariq Patel',  'tpatel@ce',   '305 Elm Blvd, Ventura, CA 93001',       'New', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Swong',    'Swong',    'Sarah Wong',   'swong@ce',    '77 Cedar Lane, Ojai, CA 93023',         'Green', 1)");
                stmt.execute("INSERT INTO Customer VALUES ('Bford',    'Bford',    'Blake Ford',   'bford@ce',    '200 Spruce Ct, Oxnard, CA 93030',       'Green', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Tcodd',    'Tcodd',    'Ted Codd',     'tcodd@db',    '123 Database St, Data, CA 93116',       'Gold', 1)");
                stmt.execute("INSERT INTO Customer VALUES ('Pchen',    'Pchen',    'Peter Chen',   'pchen@db',    '456 Database Wy, Datum, CA 93117',      'Silver', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Jgray',    'Jgray',    'Jim Gray',     'jgray@db',    '789 Database Rd, Datas, CA 93118',      'Green', 0)");
                stmt.execute("INSERT INTO Customer VALUES ('Dknuth',   'Dknuth',   'Donald Knuth', 'dknuth@cs',   '101 Compsci Ln, Comp, CA 94305',        'Gold', 0)");

                System.out.println("eMART schema reset complete.");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // ─── eDEPOT ──────────────────────────────────────────────────────────────

    private static void resetEdepot() {
        System.out.println("\n=== eDEPOT Schema Reset ===");
        System.out.println("Wallet: " + EDEPOT_WALLET);
        try {
            Properties info = new Properties();
            info.put(OracleConnection.CONNECTION_PROPERTY_USER_NAME, EDEPOT_USER);
            info.put(OracleConnection.CONNECTION_PROPERTY_PASSWORD, EDEPOT_PASS);
            OracleDataSource ods = new OracleDataSource();
            ods.setURL(EDEPOT_URL);
            ods.setConnectionProperties(info);

            try (Connection conn = ods.getConnection(); Statement stmt = conn.createStatement()) {
                System.out.println("Connected to eDEPOT.");

                // Teardown (reverse dependency order)
                dropTable(stmt, "Requested_Item");
                dropTable(stmt, "Shipped_Item");
                dropTable(stmt, "Replenish_Order");
                dropTable(stmt, "Shipping_Notice");
                dropTable(stmt, "Inventory");
                dropSequence(stmt, "notice_seq");

                // Sequences
                // Single source of truth for every Shipping_Notice ID (manual entry, manager
                // purchase orders, and auto-replenishment all draw from this one sequence so
                // IDs share the SN- scheme and can never collide).
                stmt.execute("CREATE SEQUENCE notice_seq START WITH 1000 INCREMENT BY 1");

                // Tables
                stmt.execute(
                    "CREATE TABLE Inventory (" +
                    "Stock_Number VARCHAR2(7) PRIMARY KEY, " +
                    "Manufacturer VARCHAR2(20), " +
                    "Model_Number VARCHAR2(20), " +
                    "Quantity NUMBER CHECK (Quantity >= 0), " +
                    "Min_Stock NUMBER CHECK (Min_Stock >= 0), " +
                    "Max_Stock NUMBER CHECK (Max_Stock >= 0), " +
                    "Location VARCHAR2(10) UNIQUE NOT NULL, " +
                    "Replenishment NUMBER CHECK (Replenishment >= 0), " +
                    "CONSTRAINT chk_inv_stock_format CHECK (REGEXP_LIKE(Stock_Number, '^[A-Z]{2}[0-9]{5}$')), " +
                    "CONSTRAINT chk_location_format CHECK (REGEXP_LIKE(Location, '^[A-Za-z][1-9][0-9]*$')), " +
                    "CONSTRAINT chk_min_max CHECK (Min_Stock <= Max_Stock), " +
                    "CONSTRAINT chk_max_capacity CHECK (Quantity <= Max_Stock)" +
                    ")"
                );
                System.out.println("Created table: Inventory");

                stmt.execute(
                    "CREATE TABLE Shipping_Notice (" +
                    "SN_Identifier VARCHAR2(20) PRIMARY KEY, " +
                    "Company_Name VARCHAR2(20), " +
                    "Status VARCHAR2(10) DEFAULT 'PENDING' CHECK (Status IN ('PENDING', 'RECEIVED')), " +
                    "Notice_Date DATE DEFAULT SYSDATE, " +
                    "Received_Date DATE" +
                    ")"
                );
                System.out.println("Created table: Shipping_Notice");

                stmt.execute(
                    "CREATE TABLE Replenish_Order (" +
                    "Order_ID VARCHAR2(20) PRIMARY KEY, " +
                    "Manufacturer VARCHAR2(20)" +
                    ")"
                );
                System.out.println("Created table: Replenish_Order");

                stmt.execute(
                    "CREATE TABLE Shipped_Item (" +
                    "SN_Identifier VARCHAR2(20), " +
                    "Manufacturer VARCHAR2(20), " +
                    "Model_Number VARCHAR2(20), " +
                    "Quantity NUMBER CHECK (Quantity > 0), " +
                    "PRIMARY KEY (SN_Identifier, Manufacturer, Model_Number), " +
                    "FOREIGN KEY (SN_Identifier) REFERENCES Shipping_Notice(SN_Identifier) ON DELETE CASCADE" +
                    ")"
                );
                System.out.println("Created table: Shipped_Item");

                stmt.execute(
                    "CREATE TABLE Requested_Item (" +
                    "Order_ID VARCHAR2(20), " +
                    "Stock_Number VARCHAR2(7), " +
                    "Quantity NUMBER CHECK (Quantity > 0), " +
                    "PRIMARY KEY (Order_ID, Stock_Number), " +
                    "FOREIGN KEY (Order_ID) REFERENCES Replenish_Order(Order_ID) ON DELETE CASCADE, " +
                    "FOREIGN KEY (Stock_Number) REFERENCES Inventory(Stock_Number) ON DELETE CASCADE" +
                    ")"
                );
                System.out.println("Created table: Requested_Item");

                // ── Inventory (Stock, Manufacturer, Model, Qty, Min, Max, Location, Replenishment) ──
                stmt.execute("INSERT INTO Inventory VALUES ('AA00101', 'HP',        'A6111', 2, 1, 2, 'A9',  0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00201', 'Dell',      'B420',  3, 2, 5, 'A7',  0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00202', 'eMachines', 'C3958', 4, 2, 5, 'B52', 0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00301', 'Envision',  'D720',  4, 3, 6, 'C27', 0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00302', 'Samsung',   'E712',  5, 3, 6, 'C13', 0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00401', 'Symantec',  'F2005', 7, 5, 9, 'D27', 0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00402', 'McAfee',    'G2005', 7, 5, 9, 'D15', 0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00403', 'Oracle',    'H26',   7, 5, 9, 'D3',  0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00501', 'HP',        'J1320', 3, 2, 4, 'E7',  0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00601', 'HP',        'K435',  3, 2, 5, 'F9',  0)");
                stmt.execute("INSERT INTO Inventory VALUES ('AA00602', 'Canon',     'L738',  3, 2, 5, 'F3',  0)");

                System.out.println("eDEPOT schema reset complete.");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private static void dropTable(Statement stmt, String tableName) {
        try {
            stmt.execute("DROP TABLE " + tableName);
            System.out.println("Dropped table: " + tableName);
        } catch (Exception e) {
            System.out.println("Skipped dropping " + tableName + " (does not exist).");
        }
    }

    private static void dropSequence(Statement stmt, String sequenceName) {
        try {
            stmt.execute("DROP SEQUENCE " + sequenceName);
            System.out.println("Dropped sequence: " + sequenceName);
        } catch (Exception e) {
            System.out.println("Skipped dropping " + sequenceName + " (does not exist).");
        }
    }
}
