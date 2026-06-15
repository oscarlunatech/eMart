package org.ivc.dbms;

import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import io.javalin.Javalin;
import oracle.jdbc.OracleConnection;
import oracle.jdbc.pool.OracleDataSource;

public class EdepotWebServer {

    static final String WALLET_PATH = Paths.get("Wallet_edepot").toAbsolutePath().toString().replace('\\', '/');
    static final String DB_URL = "jdbc:oracle:thin:@edepot_low?TNS_ADMIN=" + WALLET_PATH;
    static final String DB_USER = "ADMIN";
    static final String DB_PASSWORD = "XXXX";

    public static void main(String[] args) {
        
        // eDEPOT runs on port 7071 to act as an independent microservice
        Javalin app = Javalin.create().start(7071);
        System.out.println("eDEPOT Server started! Open browser to http://localhost:7071");

        // ==========================================
        // MICROSERVICE API ENDPOINTS (For eMART to consume)
        // ==========================================

        // Example: GET /api/inventory?stock_number=AA00001
        // Returns JSON data about stock availability
        app.get("/api/inventory", ctx -> {
            String stockNumber = ctx.queryParam("stock_number");
            Map<String, Object> response = new HashMap<>();
            
            if (stockNumber == null) {
                response.put("error", "Missing stock_number parameter");
                ctx.status(400).json(response);
                return;
            }

            try (Connection conn = getConnection()) {
                String query = "SELECT Quantity, Min_Stock, Max_Stock FROM Inventory WHERE Stock_Number = ?";
                try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                    pstmt.setString(1, stockNumber);
                    ResultSet rs = pstmt.executeQuery();
                    
                    if (rs.next()) {
                        response.put("stock_number", stockNumber);
                        response.put("quantity", rs.getInt("Quantity"));
                        response.put("min_stock", rs.getInt("Min_Stock"));
                        response.put("max_stock", rs.getInt("Max_Stock"));
                        response.put("status", "success");
                        ctx.json(response); // Automatically sends as application/json
                    } else {
                        response.put("error", "Stock number not found in eDEPOT");
                        ctx.status(404).json(response);
                    }
                }
            } catch (Exception e) {
                response.put("error", "Database error: " + e.getMessage());
                ctx.status(500).json(response);
            }
        });

        // POST /api/order/fill  (form-encoded: order_number, repeated stock_number & quantity)
        // Fills a customer order as one atomic transaction: verify all lines, deduct inventory,
        // then apply the manufacturer replenishment rule. Either everything succeeds or nothing
        // changes — so a partially-fulfillable order leaves the warehouse untouched.
        app.post("/api/order/fill", ctx -> {
            String orderNumber = ctx.formParam("order_number");
            List<String> stocks = ctx.formParams("stock_number");
            List<String> qtys = ctx.formParams("quantity");
            Map<String, Object> response = new HashMap<>();

            Connection conn = null;
            try {
                conn = getConnection();
                conn.setAutoCommit(false);

                if (orderNumber == null || orderNumber.trim().isEmpty() || stocks.isEmpty() || stocks.size() != qtys.size()) {
                    response.put("error", "Invalid order payload");
                    ctx.status(400).json(response);
                    return;
                }

                // Aggregate requested quantities per stock number.
                Map<String, Integer> order = new LinkedHashMap<>();
                for (int i = 0; i < stocks.size(); i++) {
                    int qty = Integer.parseInt(qtys.get(i).trim());
                    
                    // Prevent zero or negative quantity exploits
                    if (qty <= 0) {
                        response.put("error", "Invalid quantity requested for stock " + stocks.get(i));
                        ctx.status(400).json(response);
                        return;
                    }
                    
                    order.merge(stocks.get(i).trim(), qty, Integer::sum);
                }

                // 1. Verify every line can be fulfilled, and record the affected manufacturers.
                java.util.Set<String> manufacturers = new java.util.LinkedHashSet<>();
                for (Map.Entry<String, Integer> e : order.entrySet()) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT Quantity, Manufacturer FROM Inventory WHERE Stock_Number = ?")) {
                        ps.setString(1, e.getKey());
                        ResultSet rs = ps.executeQuery();
                        if (!rs.next()) throw new Exception("Stock number " + e.getKey() + " not found in eDEPOT.");
                        int available = rs.getInt("Quantity");
                        if (available < e.getValue())
                            throw new Exception("Insufficient stock for " + e.getKey() + ". Only " + available + " available.");
                        manufacturers.add(rs.getString("Manufacturer"));
                    }
                }

                // 2. Deduct inventory for the whole order.
                for (Map.Entry<String, Integer> e : order.entrySet()) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE Inventory SET Quantity = Quantity - ? WHERE Stock_Number = ?")) {
                        ps.setInt(1, e.getValue());
                        ps.setString(2, e.getKey());
                        ps.executeUpdate();
                    }
                }

                // 3. Replenishment rule: for each affected manufacturer, if 3+ of its products are
                //    now below their minimum stock level, raise a replenishment order covering ALL
                //    of that manufacturer's products below their maximum stock level (bringing each
                //    back up to max, net of stock already in transit).
                List<String> generated = new ArrayList<>();
                for (String mfg : manufacturers) {
                    int belowMin = 0;
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT COUNT(*) FROM Inventory WHERE Manufacturer = ? AND Quantity < Min_Stock")) {
                        ps.setString(1, mfg);
                        ResultSet rs = ps.executeQuery();
                        if (rs.next()) belowMin = rs.getInt(1);
                    }
                    if (belowMin < 3) continue;

                    List<String[]> reqItems = new ArrayList<>();   // {stock_number, needed_qty, model_number}
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT Stock_Number, Model_Number, (Max_Stock - Quantity - Replenishment) AS Needed " +
                            "FROM Inventory WHERE Manufacturer = ? AND Quantity < Max_Stock")) {
                        ps.setString(1, mfg);
                        ResultSet rs = ps.executeQuery();
                        while (rs.next()) {
                            int needed = rs.getInt("Needed");
                            if (needed > 0) reqItems.add(new String[]{rs.getString("Stock_Number"), String.valueOf(needed), rs.getString("Model_Number")});
                        }
                    }
                    if (reqItems.isEmpty()) continue;   // already covered by in-transit replenishment

                    // One unified ID serves as both the internal replenishment-order key and the
                    // shipping-notice ID it generates, keeping them traceable to each other.
                    String repOrderId = nextNoticeId(conn);

                    // 3a. Record the internal Replenishment Order
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO Replenish_Order (Order_ID, Manufacturer) VALUES (?, ?)")) {
                        ps.setString(1, repOrderId);
                        ps.setString(2, mfg);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO Requested_Item (Order_ID, Stock_Number, Quantity) VALUES (?, ?, ?)")) {
                        for (String[] ri : reqItems) {
                            ps.setString(1, repOrderId);
                            ps.setString(2, ri[0]);
                            ps.setInt(3, Integer.parseInt(ri[1]));
                            ps.executeUpdate();
                        }
                    }

                    // 3b. UNIFIED QUEUE FIX: Simulate the manufacturer immediately sending a Shipping Notice back.
                    // This pushes it into the eDEPOT UI queue and increments the in-transit 'Replenishment' numbers.
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO Shipping_Notice (SN_Identifier, Company_Name, Status, Notice_Date) VALUES (?, ?, 'PENDING', SYSDATE)")) {
                        ps.setString(1, repOrderId); // We use the REP Order ID as the Notice ID for traceability
                        ps.setString(2, mfg + " Freight");
                        ps.executeUpdate();
                    }
                    
                    try (PreparedStatement psShip = conn.prepareStatement(
                            "INSERT INTO Shipped_Item (SN_Identifier, Manufacturer, Model_Number, Quantity) VALUES (?, ?, ?, ?)");
                         PreparedStatement psInv = conn.prepareStatement(
                            "UPDATE Inventory SET Replenishment = Replenishment + ? WHERE Stock_Number = ?")) {
                        for (String[] ri : reqItems) {
                            int qty = Integer.parseInt(ri[1]);
                            // Log the incoming shipped items
                            psShip.setString(1, repOrderId);
                            psShip.setString(2, mfg);
                            psShip.setString(3, ri[2]); // Model_Number
                            psShip.setInt(4, qty);
                            psShip.executeUpdate();
                            
                            // Adjust the in-transit status per project requirements
                            psInv.setInt(1, qty);
                            psInv.setString(2, ri[0]);
                            psInv.executeUpdate();
                        }
                    }

                    generated.add(repOrderId + " (" + mfg + ")");
                }

                conn.commit();
                response.put("status", "success");
                response.put("order_number", orderNumber);
                response.put("replenishment_orders", generated);
                ctx.status(200).json(response);
            } catch (Exception e) {
                if (conn != null) try { conn.rollback(); } catch (Exception ignore) {}
                response.put("error", e.getMessage());
                ctx.status(400).json(response);
            } finally {
                if (conn != null) try { conn.close(); } catch (Exception ignore) {}
            }
        });

        // ==========================================
        // WAREHOUSE MANAGER UI (Receiving Dock + Live Inventory)
        // ==========================================

        app.get("/", ctx -> {
            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family: Arial, sans-serif; max-width: 900px; margin: 40px auto; padding: 20px; border: 1px solid #333; border-radius: 10px; background-color: #f4f6f9;'>");
            html.append("<div style='display: flex; align-items: center; border-bottom: 3px solid #17a2b8; padding-bottom: 10px; margin-bottom: 20px;'>");
            html.append("  <h1 style='margin: 0; color: #333;'>eDEPOT Receiving Dock</h1>");
            html.append("</div>");

            // ==========================================
            // Submit Shipping Notice (External World → eDEPOT)
            // ==========================================
            // Posts to the existing /external/shipping-notice handler, which dedups items
            // and skips blank rows, so leaving spare item rows empty is harmless.
            html.append("<h3>Submit Shipping Notice <span style='font-size:14px;color:#666;'>(External World &rarr; eDEPOT)</span></h3>");
            html.append("<form action='/external/shipping-notice' method='post' style='background:white;border:1px solid #ccc;border-radius:6px;padding:15px 20px;margin-bottom:30px;'>");
            html.append("<div style='margin-bottom:10px;color:#666;font-size:14px;'>Notice ID is assigned automatically by eDEPOT (SN-####).</div>");
            html.append("<div style='margin-bottom:15px;'>");
            html.append("<label style='display:inline-block;width:150px;'>Shipping Company:</label>");
            html.append("<input type='text' name='company_name' required placeholder='e.g. FedEx' maxlength='20' style='padding:6px;width:240px;'>");
            html.append("</div>");
            html.append("<table id='itemTable' cellpadding='4' style='width:100%;margin-bottom:10px;'>");
            html.append("<tr style='text-align:left;'><th>Manufacturer</th><th>Model Number</th><th>Quantity</th></tr>");
            for (int i = 0; i < 3; i++) {
                html.append("<tr>")
                    .append("<td><input type='text' name='manufacturer' maxlength='20' style='padding:6px;width:95%;'></td>")
                    .append("<td><input type='text' name='model_number' maxlength='20' style='padding:6px;width:95%;'></td>")
                    .append("<td><input type='number' name='quantity' min='1' style='padding:6px;width:90px;'></td>")
                    .append("</tr>");
            }
            html.append("</table>");
            html.append("<button type='button' onclick='addItemRow()' style='background:#6c757d;color:white;border:none;padding:6px 12px;border-radius:4px;cursor:pointer;margin-right:10px;'>+ Add Item</button>");
            html.append("<button type='submit' style='background:#17a2b8;color:white;border:none;padding:8px 16px;border-radius:4px;cursor:pointer;'>Submit Notice</button>");
            html.append("</form>");
            html.append("<script>function addItemRow(){var r=document.getElementById('itemTable').insertRow(-1);")
                .append("r.innerHTML=\"<td><input type='text' name='manufacturer' maxlength='20' style='padding:6px;width:95%;'></td>")
                .append("<td><input type='text' name='model_number' maxlength='20' style='padding:6px;width:95%;'></td>")
                .append("<td><input type='number' name='quantity' min='1' style='padding:6px;width:90px;'></td>\";}</script>");

            try (Connection conn = getConnection()) {

                // ==========================================
                // Unified Pending Shipments List
                // ==========================================
                html.append("<h3>Pending Shipments <span style='font-size:14px;color:#666;'>(Awaiting Reception)</span></h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color: #ffc107;'><th>Notice ID</th><th>Company</th><th>Items</th><th>Action</th></tr>");

                String pendingQuery =
                    "SELECT sn.SN_Identifier, sn.Company_Name, " +
                    "LISTAGG(si.Manufacturer || ' ' || si.Model_Number || ' (x' || si.Quantity || ')', ', ') " +
                    "WITHIN GROUP (ORDER BY si.Manufacturer) AS Items " +
                    "FROM Shipping_Notice sn LEFT JOIN Shipped_Item si ON sn.SN_Identifier = si.SN_Identifier " +
                    "WHERE sn.Status = 'PENDING' " +
                    "GROUP BY sn.SN_Identifier, sn.Company_Name " +
                    "ORDER BY sn.SN_Identifier";
                    
                try (PreparedStatement pstmt = conn.prepareStatement(pendingQuery)) {
                    ResultSet rs = pstmt.executeQuery();
                    boolean hasPending = false;
                    while (rs.next()) {
                        hasPending = true;
                        String snId = rs.getString("SN_Identifier");
                        String items = rs.getString("Items");
                        html.append("<tr>")
                            .append("<td><strong>").append(snId).append("</strong></td>")
                            .append("<td>").append(rs.getString("Company_Name")).append("</td>")
                            .append("<td style='font-size:14px;'>").append(items != null ? items : "<em>No items</em>").append("</td>")
                            .append("<td>")
                            .append("<form action='/external/receive-shipment' method='post' style='margin:0;'>")
                            .append("<input type='hidden' name='sn_identifier' value='").append(snId).append("'>")
                            .append("<button type='submit' style='background:#28a745;color:white;border:none;padding:6px 12px;border-radius:4px;cursor:pointer;'>Receive</button>")
                            .append("</form>")
                            .append("</td>")
                            .append("</tr>");
                    }
                    if (!hasPending) html.append("<tr><td colspan='4' style='text-align:center;'>No pending shipments.</td></tr>");
                }
                html.append("</table>");

                // ==========================================
                // Update Inventory Settings
                // ==========================================
                html.append("<h3>Update Inventory Settings</h3>");
                html.append("<p style='font-size:13px; color:#666;'>Initialize or update the minimum/maximum thresholds and location for a stock item.</p>");
                html.append("<form action='/external/update-inventory' method='post' style='background:white;border:1px solid #ccc;border-radius:6px;padding:15px 20px;margin-bottom:30px;'>");
                html.append("  <input type='text' name='stock_number' required placeholder='Stock # (e.g. AA00102)' style='padding:6px;width:200px;margin-right:10px;'>");
                html.append("  <input type='number' name='min_stock' min='0' placeholder='Min Stock' style='padding:6px;width:120px;margin-right:10px;'>");
                html.append("  <input type='number' name='max_stock' min='1' placeholder='Max Stock' style='padding:6px;width:120px;margin-right:10px;'>");
                html.append("  <input type='text' name='location' placeholder='Location (e.g. Z1)' style='padding:6px;width:150px;margin-right:10px;'>");
                html.append("  <button type='submit' style='background:#007bff;color:white;border:none;padding:8px 16px;border-radius:4px;cursor:pointer;'>Update Settings</button>");
                html.append("</form>");

                // ==========================================
                // Check Item Quantity (§3.2) — look up on-hand stock by stock number
                // ==========================================
                html.append("<h3>Check Item Quantity <span style='font-size:14px;color:#666;'>(by Stock Number)</span></h3>");
                html.append("<form action='/check-stock' method='get' style='background:white;border:1px solid #ccc;border-radius:6px;padding:15px 20px;margin-bottom:30px;'>");
                html.append("  <input type='text' name='stock_number' required placeholder='Stock # (e.g. AA00101)' style='padding:6px;width:240px;margin-right:10px;'>");
                html.append("  <button type='submit' style='background:#17a2b8;color:white;border:none;padding:8px 16px;border-radius:4px;cursor:pointer;'>Check Stock</button>");
                html.append("</form>");

                // ==========================================
                // Live Inventory
                // ==========================================
                html.append("<h3>Live Inventory Status</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color: #17a2b8; color: white;'><th>Stock #</th><th>Manufacturer</th><th>Model</th><th>Location</th><th>Current Qty</th><th>Min/Max Thresholds</th><th>Active Replenishment</th></tr>");

                String query = "SELECT * FROM Inventory ORDER BY Stock_Number";
                try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                    ResultSet rs = pstmt.executeQuery();
                    while (rs.next()) {
                        int qty = rs.getInt("Quantity");
                        int min = rs.getInt("Min_Stock");

                        // Highlight rows that are dangerously close to minimum stock
                        String rowStyle = (qty <= min) ? "background-color: #f8d7da;" : "";

                        html.append("<tr style='").append(rowStyle).append("'>")
                            .append("<td><strong>").append(rs.getString("Stock_Number")).append("</strong></td>")
                            .append("<td>").append(rs.getString("Manufacturer")).append("</td>")
                            .append("<td>").append(rs.getString("Model_Number")).append("</td>")
                            .append("<td>").append(rs.getString("Location")).append("</td>")
                            .append("<td><strong>").append(qty).append("</strong></td>")
                            .append("<td>").append(min).append(" / ").append(rs.getInt("Max_Stock")).append("</td>")
                            .append("<td>").append(rs.getInt("Replenishment")).append("</td>")
                            .append("</tr>");
                    }
                }
                html.append("</table>");

            } catch (Exception e) {
                html.append("<p style='color:red;'>Database Error: ").append(e.getMessage()).append("</p>");
            }

            html.append("</body></html>");
            ctx.html(html.toString());
        });

        // Check an item's quantity in the inventory for a given stock number (§3.2).
        app.get("/check-stock", ctx -> {
            String stockNumber = ctx.queryParam("stock_number");

            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family:Arial;max-width:600px;margin:40px auto;border:1px solid #ccc;padding:20px;border-radius:10px;'>");
            html.append("<a href='/'>&larr; Back to Warehouse</a><br><br>");

            if (stockNumber == null || stockNumber.trim().isEmpty()) {
                html.append("<h2 style='color:red;'>Please provide a stock number.</h2></body></html>");
                ctx.html(html.toString());
                return;
            }
            stockNumber = stockNumber.trim();

            try (Connection conn = getConnection()) {
                String query = "SELECT Manufacturer, Model_Number, Quantity, Min_Stock, Max_Stock, Location, Replenishment " +
                               "FROM Inventory WHERE UPPER(Stock_Number) = UPPER(?)";
                try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                    pstmt.setString(1, stockNumber);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) {
                        int qty = rs.getInt("Quantity");
                        html.append("<h2>Inventory for ").append(stockNumber.toUpperCase()).append("</h2>");
                        html.append("<p style='font-size:18px;'><strong>Current Quantity: ").append(qty).append("</strong></p>");
                        html.append("<table border='1' cellpadding='8' style='border-collapse:collapse;width:100%;'>");
                        html.append("<tr style='background:#17a2b8;color:white;'><th>Manufacturer</th><th>Model</th><th>Location</th><th>Min/Max</th><th>In Transit</th></tr>");
                        html.append("<tr>")
                            .append("<td>").append(rs.getString("Manufacturer")).append("</td>")
                            .append("<td>").append(rs.getString("Model_Number")).append("</td>")
                            .append("<td>").append(rs.getString("Location")).append("</td>")
                            .append("<td>").append(rs.getInt("Min_Stock")).append(" / ").append(rs.getInt("Max_Stock")).append("</td>")
                            .append("<td>").append(rs.getInt("Replenishment")).append("</td>")
                            .append("</tr></table>");
                    } else {
                        html.append("<h2 style='color:red;'>Stock number ").append(stockNumber.toUpperCase()).append(" not found in eDEPOT.</h2>");
                    }
                }
            } catch (Exception e) {
                html.append("<p style='color:red;'>Database Error: ").append(e.getMessage()).append("</p>");
            }

            html.append("</body></html>");
            ctx.html(html.toString());
        });

        // ==========================================
        // EXTERNAL WORLD TRANSACTION HANDLERS
        // ==========================================

        // Receive a shipping notice: record it, and add quantities to Replenishment.
        // Products not already in inventory get a brand-new stock number assigned.
        app.post("/external/shipping-notice", ctx -> {
            String snId = null;   // eDEPOT mints the unified SN- ID once a connection is open
            String company = ctx.formParam("company_name");
            List<String> mfgs = ctx.formParams("manufacturer");
            List<String> models = ctx.formParams("model_number");
            List<String> qtys = ctx.formParams("quantity");

            Connection conn = null;
            try {
                conn = getConnection();
                conn.setAutoCommit(false);

                if (company == null || company.trim().isEmpty()) {
                    throw new Exception("Shipping company name is required.");
                }
                // eDEPOT assigns the notice ID itself so every notice shares the SN- scheme and
                // can't collide; any client-supplied sn_identifier is intentionally ignored.
                snId = nextNoticeId(conn);

                // Collapse the form rows into a deduplicated, ordered list of items.
                Map<String, Integer> itemQty = new LinkedHashMap<>();
                Map<String, String[]> itemInfo = new LinkedHashMap<>();
                for (int i = 0; i < mfgs.size(); i++) {
                    String mfg = mfgs.get(i) == null ? "" : mfgs.get(i).trim();
                    String model = (i < models.size() && models.get(i) != null) ? models.get(i).trim() : "";
                    String qStr = (i < qtys.size() && qtys.get(i) != null) ? qtys.get(i).trim() : "";
                    if (mfg.isEmpty() || model.isEmpty() || qStr.isEmpty()) continue;
                    int q = Integer.parseInt(qStr);
                    if (q <= 0) continue;
                    String key = mfg.toUpperCase() + "||" + model.toUpperCase();
                    itemQty.merge(key, q, Integer::sum);
                    itemInfo.putIfAbsent(key, new String[]{mfg, model});
                }
                if (itemQty.isEmpty()) {
                    throw new Exception("At least one valid item (manufacturer, model, quantity > 0) is required.");
                }

                // Record the notice header.
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO Shipping_Notice (SN_Identifier, Company_Name, Status, Notice_Date) VALUES (?, ?, 'PENDING', SYSDATE)")) {
                    ps.setString(1, snId);
                    ps.setString(2, company.trim());
                    ps.executeUpdate();
                }

                List<String> newProducts = new ArrayList<>();
                List<String[]> newStock = new ArrayList<>();   // {stock_number, manufacturer, model} for eMART catalog sync
                for (Map.Entry<String, Integer> e : itemQty.entrySet()) {
                    String[] info = itemInfo.get(e.getKey());
                    String mfg = info[0], model = info[1];
                    int q = e.getValue();

                    // Record the line item on the notice.
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO Shipped_Item (SN_Identifier, Manufacturer, Model_Number, Quantity) VALUES (?, ?, ?, ?)")) {
                        ps.setString(1, snId);
                        ps.setString(2, mfg);
                        ps.setString(3, model);
                        ps.setInt(4, q);
                        ps.executeUpdate();
                    }

                    // Find the existing stock number, or assign a new one for a new product.
                    String stock = null;
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT Stock_Number FROM Inventory WHERE UPPER(Manufacturer) = UPPER(?) AND UPPER(Model_Number) = UPPER(?)")) {
                        ps.setString(1, mfg);
                        ps.setString(2, model);
                        ResultSet rs = ps.executeQuery();
                        if (rs.next()) stock = rs.getString(1);
                    }

                    if (stock != null) {
                        // Known product: add the incoming quantity to in-transit replenishment.
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE Inventory SET Replenishment = Replenishment + ? WHERE Stock_Number = ?")) {
                            ps.setInt(1, q);
                            ps.setString(2, stock);
                            ps.executeUpdate();
                        }
                    } else {
                        // New product: assign a stock number, location, and default stock levels.
                        stock = getNextStockNumber(conn);
                        String location = getNextLocation(conn);
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO Inventory (Stock_Number, Manufacturer, Model_Number, Quantity, Min_Stock, Max_Stock, Location, Replenishment) " +
                                "VALUES (?, ?, ?, 0, 1, ?, ?, ?)")) {
                            ps.setString(1, stock);
                            ps.setString(2, mfg);
                            ps.setString(3, model);
                            ps.setInt(4, q);          // Max_Stock seeded to the first shipment size
                            ps.setString(5, location);
                            ps.setInt(6, q);          // Replenishment
                            ps.executeUpdate();
                        }
                        newProducts.add(mfg + " " + model + " &rarr; " + stock + " @ " + location);
                        newStock.add(new String[]{stock, mfg, model});
                    }
                }

                conn.commit();

                // Tell eMART about each newly assigned stock number so the product enters its
                // catalog and becomes sellable. Done after commit and best-effort: eDEPOT is the
                // authoritative source of stock numbers, so a transient eMART outage must not roll
                // back a received notice — it just defers the catalog listing.
                List<String> catalogFailures = new ArrayList<>();
                for (String[] np : newStock) {
                    try {
                        String form = "stock_number=" + java.net.URLEncoder.encode(np[0], "UTF-8") +
                                      "&manufacturer=" + java.net.URLEncoder.encode(np[1], "UTF-8") +
                                      "&model_number=" + java.net.URLEncoder.encode(np[2], "UTF-8");
                        java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                                .uri(java.net.URI.create("http://localhost:7070/api/catalog/new-product"))
                                .header("Content-Type", "application/x-www-form-urlencoded")
                                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(form))
                                .build();
                        java.net.http.HttpResponse<String> resp = java.net.http.HttpClient.newHttpClient()
                                .send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
                        if (resp.statusCode() != 200) catalogFailures.add(np[0]);
                    } catch (Exception ex) {
                        catalogFailures.add(np[0]);
                    }
                }

                StringBuilder ok = new StringBuilder();
                ok.append("<html><body style='font-family:Arial;max-width:600px;margin:40px auto;border:1px solid #ccc;padding:20px;border-radius:10px;'>");
                ok.append("<h2 style='color:#28a745;'>Shipping Notice ").append(snId).append(" Processed</h2>");
                ok.append("<p>Quantities added to replenishment (in-transit).</p>");
                if (!newProducts.isEmpty()) {
                    ok.append("<p><strong>New stock numbers assigned:</strong></p><ul>");
                    for (String np : newProducts) ok.append("<li>").append(np).append("</li>");
                    ok.append("</ul>");
                    if (catalogFailures.isEmpty()) {
                        ok.append("<p style='color:#28a745;'>Added to the eMART catalog &mdash; now searchable/sellable. (Manager should set category, price &amp; warranty.)</p>");
                    } else {
                        ok.append("<p style='color:#856404;background:#fff3cd;padding:8px;border-radius:4px;'>Could not reach eMART to list: ")
                          .append(String.join(", ", catalogFailures))
                          .append(". Start eMART and re-submit, or add these to the catalog manually.</p>");
                    }
                }
                ok.append("<a href='/' style='color:white;background:#17a2b8;padding:10px 20px;text-decoration:none;border-radius:4px;'>Back to Warehouse</a>");
                ok.append("</body></html>");
                ctx.header("X-Notice-Id", snId);   // let programmatic callers (eMART manager) learn the assigned ID
                ctx.html(ok.toString());
            } catch (Exception e) {
                if (conn != null) try { conn.rollback(); } catch (Exception ignore) {}
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Shipping Notice Failed</h2><p>" + e.getMessage() + "</p><a href='/'>Back to Warehouse</a></body></html>");
            } finally {
                if (conn != null) try { conn.close(); } catch (Exception ignore) {}
            }
        });

        // Receive a shipment against a prior notice: move replenishment into on-hand quantity.
        app.post("/external/receive-shipment", ctx -> {
            String snId = ctx.formParam("sn_identifier");

            Connection conn = null;
            try {
                conn = getConnection();
                conn.setAutoCommit(false);

                if (snId == null || snId.trim().isEmpty()) {
                    throw new Exception("Shipping notice ID is required.");
                }
                snId = snId.trim();

                // The shipment must have a prior, not-yet-received notice.
                String status = null;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT Status FROM Shipping_Notice WHERE SN_Identifier = ?")) {
                    ps.setString(1, snId);
                    ResultSet rs = ps.executeQuery();
                    if (rs.next()) status = rs.getString(1);
                }
                if (status == null) throw new Exception("No shipping notice found for " + snId + ".");
                if ("RECEIVED".equals(status)) throw new Exception("Shipment for " + snId + " was already received.");

                // Read the notice's line items.
                List<String[]> items = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT Manufacturer, Model_Number, Quantity FROM Shipped_Item WHERE SN_Identifier = ?")) {
                    ps.setString(1, snId);
                    ResultSet rs = ps.executeQuery();
                    while (rs.next()) {
                        items.add(new String[]{rs.getString(1), rs.getString(2), String.valueOf(rs.getInt(3))});
                    }
                }

                for (String[] item : items) {
                    String mfg = item[0], model = item[1];
                    int shipped = Integer.parseInt(item[2]);

                    int currentQty = 0, maxStock = 0, repl = 0;
                    String stock = null;
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT Stock_Number, Quantity, Max_Stock, Replenishment FROM Inventory WHERE UPPER(Manufacturer) = UPPER(?) AND UPPER(Model_Number) = UPPER(?)")) {
                        ps.setString(1, mfg);
                        ps.setString(2, model);
                        ResultSet rs = ps.executeQuery();
                        if (rs.next()) {
                            stock = rs.getString("Stock_Number");
                            currentQty = rs.getInt("Quantity");
                            maxStock = rs.getInt("Max_Stock");
                            repl = rs.getInt("Replenishment");
                        }
                    }
                    if (stock == null) throw new Exception("Inventory record missing for " + mfg + " " + model + ".");

                    // Never store more than the maximum stock level; clear the in-transit amount.
                    int newQty = Math.min(currentQty + shipped, maxStock);
                    int newRepl = Math.max(0, repl - shipped);
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE Inventory SET Quantity = ?, Replenishment = ? WHERE Stock_Number = ?")) {
                        ps.setInt(1, newQty);
                        ps.setInt(2, newRepl);
                        ps.setString(3, stock);
                        ps.executeUpdate();
                    }
                }

                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE Shipping_Notice SET Status = 'RECEIVED', Received_Date = SYSDATE WHERE SN_Identifier = ?")) {
                    ps.setString(1, snId);
                    ps.executeUpdate();
                }

                conn.commit();
                ctx.redirect("/");
            } catch (Exception e) {
                if (conn != null) try { conn.rollback(); } catch (Exception ignore) {}
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Receive Shipment Failed</h2><p>" + e.getMessage() + "</p><a href='/'>Back to Warehouse</a></body></html>");
            } finally {
                if (conn != null) try { conn.close(); } catch (Exception ignore) {}
            }
        });

        // ==========================================
        // Update Inventory Thresholds & Location
        // ==========================================
        app.post("/external/update-inventory", ctx -> {
            String stockNumber = ctx.formParam("stock_number");
            String minStock = ctx.formParam("min_stock");
            String maxStock = ctx.formParam("max_stock");
            String location = ctx.formParam("location");

            Connection conn = null;
            try {
                conn = getConnection();
                conn.setAutoCommit(false);
                
                List<String> sets = new ArrayList<>();
                List<Object> params = new ArrayList<>();
                
                Integer newMin = null, newMax = null;
                if (minStock != null && !minStock.trim().isEmpty()) {
                    newMin = Integer.valueOf(minStock.trim());
                    sets.add("Min_Stock = ?");
                    params.add(newMin);
                }
                if (maxStock != null && !maxStock.trim().isEmpty()) {
                    newMax = Integer.valueOf(maxStock.trim());
                    sets.add("Max_Stock = ?");
                    params.add(newMax);
                }
                if (location != null && !location.trim().isEmpty()) {
                    sets.add("Location = ?");
                    params.add(location.trim());
                }
                
                if (sets.isEmpty()) {
                    ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>No values provided to update.</h2><a href='/'>Back to Warehouse</a></body></html>");
                    return;
                }
                
                // Min must never exceed Max. A blank field keeps its current DB value, so pull the
                // existing thresholds and fill the gaps before comparing — this catches both a new
                // Min above the existing Max and a new Max below the existing Min.
                if (newMin != null || newMax != null) {
                    int curMin = 0, curMax = 0;
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT Min_Stock, Max_Stock FROM Inventory WHERE UPPER(Stock_Number) = UPPER(?)")) {
                        ps.setString(1, stockNumber == null ? "" : stockNumber.trim());
                        ResultSet rs = ps.executeQuery();
                        if (!rs.next()) {
                            ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Stock Number not found.</h2><a href='/'>Back to Warehouse</a></body></html>");
                            return;
                        }
                        curMin = rs.getInt("Min_Stock");
                        curMax = rs.getInt("Max_Stock");
                    }
                    int effMin = (newMin != null) ? newMin : curMin;
                    int effMax = (newMax != null) ? newMax : curMax;
                    if (effMin > effMax) {
                        ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Invalid thresholds: Min Stock (" + effMin + ") cannot exceed Max Stock (" + effMax + ").</h2><a href='/'>Back to Warehouse</a></body></html>");
                        return;
                    }
                }

                String sql = "UPDATE Inventory SET " + String.join(", ", sets) + " WHERE UPPER(Stock_Number) = UPPER(?)";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    int i = 1;
                    for (Object p : params) ps.setObject(i++, p);
                    ps.setString(i, stockNumber.trim());
                    
                    if (ps.executeUpdate() > 0) {
                        conn.commit();
                        ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:#28a745;'>Inventory Settings Updated!</h2><a href='/'>Back to Warehouse</a></body></html>");
                    } else {
                        conn.rollback();
                        ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Stock Number not found.</h2><a href='/'>Back to Warehouse</a></body></html>");
                    }
                }
            } catch (Exception e) {
                if (conn != null) try { conn.rollback(); } catch (Exception ex) {}
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Update Failed</h2><p>" + e.getMessage() + "</p><a href='/'>Back to Warehouse</a></body></html>");
            } finally {
                if (conn != null) try { conn.close(); } catch (Exception ex) {}
            }
        });
    }

    // Mints the next unified Shipping_Notice ID (SN-nnnn) from the shared eDEPOT sequence.
    // Every notice — manual entry, manager purchase order, and auto-replenishment — goes
    // through here, so all IDs share one scheme and the sequence guarantees no collisions.
    private static String nextNoticeId(Connection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 'SN-' || notice_seq.NEXTVAL FROM dual")) {
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getString(1);
        }
    }

    // Generates the next sequential stock number in XXnnnnn format off the current max.
    private static String getNextStockNumber(Connection conn) throws Exception {
        String maxStock = null;
        try (PreparedStatement ps = conn.prepareStatement("SELECT MAX(Stock_Number) FROM Inventory")) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) maxStock = rs.getString(1);
        }
        if (maxStock == null) return "AA00001";

        char c1 = maxStock.charAt(0);
        char c2 = maxStock.charAt(1);
        int num = Integer.parseInt(maxStock.substring(2)) + 1;
        if (num > 99999) {                 // roll the two-letter prefix on overflow
            num = 1;
            if (c2 < 'Z') c2++;
            else { c2 = 'A'; c1++; }
        }
        return "" + c1 + c2 + String.format("%05d", num);
    }

    // Assigns a placeholder location (letter + number) for a brand-new product.
    private static String getNextLocation(Connection conn) throws Exception {
        // The original COUNT-based logic was not safe for deletions with a UNIQUE constraint.
        // This new logic finds the highest number used in a 'Z' location (the placeholder
        // prefix) and increments it, ensuring a unique location is always generated.
        int nextNum = 1;
        String sql = "SELECT MAX(TO_NUMBER(SUBSTR(Location, 2))) FROM Inventory WHERE REGEXP_LIKE(Location, '^Z[1-9][0-9]*$')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                nextNum = rs.getInt(1) + 1;
                if (rs.wasNull()) { // No 'Z' locations found, MAX is NULL.
                    nextNum = 1;
                }
            }
        }
        return "Z" + nextNum;
    }

    private static Connection getConnection() throws Exception {
        Properties info = new Properties();
        info.put(OracleConnection.CONNECTION_PROPERTY_USER_NAME, DB_USER);
        info.put(OracleConnection.CONNECTION_PROPERTY_PASSWORD, DB_PASSWORD);
        OracleDataSource ods = new OracleDataSource();
        ods.setURL(DB_URL);
        ods.setConnectionProperties(info);
        return ods.getConnection();
    }
}