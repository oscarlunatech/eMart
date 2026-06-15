package org.ivc.dbms;

import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import io.javalin.Javalin;
import oracle.jdbc.OracleConnection;
import oracle.jdbc.pool.OracleDataSource;

public class EmartWebServer {

    static final String WALLET_PATH = Paths.get("Wallet_emart").toAbsolutePath().toString().replace('\\', '/');
    static final String DB_URL = "jdbc:oracle:thin:@emart_low?TNS_ADMIN=" + WALLET_PATH;
    static final String DB_USER = "ADMIN";
    static final String DB_PASSWORD = "XXXX";

    public static void main(String[] args) {
        
        Javalin app = Javalin.create().start(7070);
        System.out.println("Server started! Open your browser to http://localhost:7070");

        // ==========================================
        // 0. AUTHENTICATION & REGISTRATION
        // ==========================================
        
        app.get("/login", ctx -> {
            String html = "<html><body style='font-family: Arial, sans-serif; max-width: 400px; margin: 100px auto; padding: 20px; border: 1px solid #ccc; border-radius: 10px; text-align: center;'>" +
                "<h2>eMART Login</h2>" +
                "<p>Please enter your email and password.</p>" +
                "<form action='/login' method='post'>" +
                "  <input type='email' name='email' required placeholder='Email Address' style='width: 100%; padding: 10px; margin-bottom: 10px; box-sizing: border-box;'>" +
                "  <input type='password' name='password' required placeholder='Password' style='width: 100%; padding: 10px; margin-bottom: 15px; box-sizing: border-box;'>" +
                "  <button type='submit' style='width: 100%; padding: 10px; background: #007bff; color: white; border: none; border-radius: 4px; cursor: pointer;'>Login</button>" +
                "</form>" +
                "<p style='font-size: 14px;'>Don't have an account? <a href='/register' style='color: #007bff; text-decoration: none;'>Register here</a></p>" +
                "</body></html>";
            ctx.html(html);
        });

        app.post("/login", ctx -> {
            String email = ctx.formParam("email");
            String password = ctx.formParam("password");
            
            try (Connection conn = getConnection()) {
                String query = "SELECT Customer_Identifier FROM Customer WHERE Email = ? AND Password = ?";
                try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                    pstmt.setString(1, email);
                    pstmt.setString(2, password);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) {
                        ctx.redirect("/?customer_id=" + rs.getString("Customer_Identifier"));
                    } else {
                        ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'><h2 style='color:red;'>Error: Invalid email or password.</h2><a href='/login'>Try Again</a></body></html>");
                    }
                }
            } catch (Exception e) {
                ctx.html("<html><body><h2>Database Error</h2><p>" + e.getMessage() + "</p></body></html>");
            }
        });

        app.get("/register", ctx -> {
            String html = "<html><body style='font-family: Arial, sans-serif; max-width: 400px; margin: 50px auto; padding: 20px; border: 1px solid #ccc; border-radius: 10px; text-align: center;'>" +
                "<h2>Create eMART Account</h2>" +
                "<form action='/register' method='post'>" +
                "  <input type='text' name='name' required placeholder='Full Name' style='width: 100%; padding: 10px; margin-bottom: 10px; box-sizing: border-box;'>" +
                "  <input type='email' name='email' required placeholder='Email Address' style='width: 100%; padding: 10px; margin-bottom: 10px; box-sizing: border-box;'>" +
                "  <input type='password' name='password' required placeholder='Password' style='width: 100%; padding: 10px; margin-bottom: 10px; box-sizing: border-box;'>" +
                "  <input type='text' name='address' required placeholder='Home Address' style='width: 100%; padding: 10px; margin-bottom: 15px; box-sizing: border-box;'>" +
                "  <button type='submit' style='width: 100%; padding: 10px; background: #28a745; color: white; border: none; border-radius: 4px; cursor: pointer;'>Register</button>" +
                "</form>" +
                "<a href='/login' style='color: #6c757d; text-decoration: none; font-size: 14px;'>&larr; Back to Login</a>" +
                "</body></html>";
            ctx.html(html);
        });

        app.post("/register", ctx -> {
            String name = ctx.formParam("name");
            String email = ctx.formParam("email");
            String password = ctx.formParam("password");
            String address = ctx.formParam("address");

            try (Connection conn = getConnection()) {
                String customerId = "ERROR";
                String seqQuery = "SELECT 'CUST' || cust_seq.NEXTVAL FROM dual";
                try (PreparedStatement pstmt = conn.prepareStatement(seqQuery)) {
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) customerId = rs.getString(1); 
                }

                String insertQuery = "INSERT INTO Customer (Customer_Identifier, Password, Name, Email, Address, Status, Manager) VALUES (?, ?, ?, ?, ?, 'New', 0)";
                try (PreparedStatement pstmt = conn.prepareStatement(insertQuery)) {
                    pstmt.setString(1, customerId);
                    pstmt.setString(2, password);
                    pstmt.setString(3, name);
                    pstmt.setString(4, email);
                    pstmt.setString(5, address);
                    pstmt.executeUpdate();
                    
                    ctx.html("<html><body style='font-family: Arial; text-align: center; margin-top: 50px;'>" +
                             "<h2 style='color: #28a745;'>Registration Successful!</h2>" +
                             "<p>Welcome to eMART, " + name + ".</p>" +
                             "<p>Your unique Customer ID is: <strong>" + customerId + "</strong></p>" +
                             "<a href='/login' style='padding: 10px 20px; background: #007bff; color: white; text-decoration: none; border-radius: 4px;'>Proceed to Login</a>" +
                             "</body></html>");
                }
            } catch (Exception e) {
                ctx.html("<html><body style='font-family: Arial; text-align: center; margin-top: 50px;'>" +
                         "<h2 style='color: red;'>Registration Failed</h2>" +
                         "<p>" + e.getMessage() + "</p>" +
                         "<a href='/register'>Try Again</a>" +
                         "</body></html>");
            }
        });

        // ==========================================
        // MICROSERVICE API (consumed by eDEPOT)
        // ==========================================

        // eDEPOT calls this when it assigns a NEW stock number to a product it has
        // received for the first time, so the product enters the eMART catalog and
        // becomes searchable/sellable. Creates a stub listing (Uncategorized, $0,
        // 0-month warranty) that the manager then merchandises. Idempotent.
        app.post("/api/catalog/new-product", ctx -> {
            String stockNumber = ctx.formParam("stock_number");
            String manufacturer = ctx.formParam("manufacturer");
            String modelNumber = ctx.formParam("model_number");
            Map<String, Object> response = new HashMap<>();

            if (stockNumber == null || stockNumber.trim().isEmpty()) {
                response.put("error", "Missing stock_number");
                ctx.status(400).json(response);
                return;
            }
            stockNumber = stockNumber.trim();

            try (Connection conn = getConnection()) {
                // Skip if the catalog already lists this stock number.
                try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM Catalog WHERE Stock_Number = ?")) {
                    ps.setString(1, stockNumber);
                    if (ps.executeQuery().next()) {
                        response.put("status", "exists");
                        response.put("stock_number", stockNumber);
                        ctx.json(response);
                        return;
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO Catalog (Stock_Number, Category, Manufacturer, Model_Number, Warranty, Price) " +
                        "VALUES (?, 'Uncategorized', ?, ?, 0, 0)")) {
                    ps.setString(1, stockNumber);
                    ps.setString(2, manufacturer == null ? "" : manufacturer.trim());
                    ps.setString(3, modelNumber == null ? "" : modelNumber.trim());
                    ps.executeUpdate();
                }
                response.put("status", "created");
                response.put("stock_number", stockNumber);
                ctx.json(response);
            } catch (Exception e) {
                response.put("error", e.getMessage());
                ctx.status(500).json(response);
            }
        });

        // ==========================================
        // 1. CUSTOMER INTERFACE (Storefront & Search)
        // ==========================================
        
        app.get("/", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            if (customerId == null || customerId.isEmpty()) { ctx.redirect("/login"); return; }

            String customerName = "Shopper";
            int cartCount = 0;
            boolean isManager = false;
            
            try (Connection conn = getConnection()) {
                // Get Name and Manager status
                try (PreparedStatement pstmt = conn.prepareStatement("SELECT Name, Manager FROM Customer WHERE Customer_Identifier = ?")) {
                    pstmt.setString(1, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) {
                        customerName = rs.getString("Name");
                        isManager = rs.getInt("Manager") == 1;
                    }
                }
                // Get Cart Count
                try (PreparedStatement pstmt = conn.prepareStatement("SELECT SUM(Quantity) AS TotalItems FROM Cart_Item WHERE Customer_Identifier = ?")) {
                    pstmt.setString(1, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) cartCount = rs.getInt("TotalItems");
                }
            } catch (Exception e) { e.printStackTrace(); }

            String html = "<html>" +
                "<head><title>eMART Store</title></head>" +
                "<body style='font-family: Arial, sans-serif; max-width: 800px; margin: 40px auto; padding: 20px; border: 1px solid #ccc; border-radius: 10px; background: #fdfdfd;'>" +
                "<div style='display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; border-bottom: 2px solid #007bff; padding-bottom: 10px; margin-bottom: 20px; gap: 10px;'>" +
                "  <h1 style='margin: 0; color: #333;'>Welcome to eMART, " + customerName + "!</h1>" +
                "  <div>" +
                (isManager ? "    <a href='/manager?customer_id=" + customerId + "' style='background: #6c757d; color: white; padding: 8px 15px; text-decoration: none; border-radius: 4px; margin-right: 15px;'>Manager Dashboard</a>" : "") +
                "    <a href='/orders?customer_id=" + customerId + "' style='background: #17a2b8; color: white; padding: 8px 15px; text-decoration: none; border-radius: 4px; margin-right: 15px;'>My Orders</a>" +
                "    <a href='/cart?customer_id=" + customerId + "' style='background: #28a745; color: white; padding: 8px 15px; text-decoration: none; border-radius: 4px; margin-right: 15px;'>Cart (" + cartCount + ")</a>" +                "    <a href='/login' style='color: #dc3545; text-decoration: none; font-weight: bold;'>Logout</a>" +
                "  </div>" +
                "</div>" +
                "<h3>Advanced Catalog Search</h3>" +
                "<p style='color: #555; font-size: 14px;'>Fill out any combination of fields below to filter the catalog.</p>" +
                "<form action='/search' method='get' style='background: white; padding: 20px; border: 1px solid #eee; border-radius: 8px;'>" +
                "  <input type='hidden' name='customer_id' value='" + customerId + "'>" + 
                "  <div style='display: flex; gap: 10px; margin-bottom: 10px;'>" +
                "    <input type='text' name='stock_number' placeholder='Stock # (e.g. AA00001)' style='flex: 1; padding: 8px;'>" +
                "    <input type='text' name='category' placeholder='Category (e.g. computers)' style='flex: 1; padding: 8px;'>" +
                "  </div>" +
                "  <div style='display: flex; gap: 10px; margin-bottom: 10px;'>" +
                "    <input type='text' name='manufacturer' placeholder='Manufacturer (e.g. Dell)' style='flex: 1; padding: 8px;'>" +
                "    <input type='text' name='model_number' placeholder='Model # (e.g. XPS-15)' style='flex: 1; padding: 8px;'>" +
                "  </div>" +
                "  <div style='display: flex; gap: 10px; margin-bottom: 10px;'>" +
                "    <input type='text' name='attr_name' placeholder='Attribute Name (e.g. Memory)' style='flex: 1; padding: 8px;'>" +
                "    <input type='text' name='attr_val' placeholder='Attribute Value (e.g. 16GB)' style='flex: 1; padding: 8px;'>" +
                "  </div>" +
                "  <div style='margin-bottom: 15px;'>" +
                "    <input type='text' name='compatible_with' placeholder='Find items compatible with Stock # (e.g. AA00001)' style='width: 100%; padding: 8px; box-sizing: border-box;'>" +
                "  </div>" +
                "  <button type='submit' style='width: 100%; padding: 10px 15px; background: #007bff; color: white; border: none; border-radius: 4px; font-size: 16px; cursor: pointer;'>Run Search</button>" +
                "</form>" +
                "</body></html>";
            ctx.html(html);
        });

        app.get("/search", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            if (customerId == null || customerId.isEmpty()) { ctx.redirect("/login"); return; }

            // Get parameters to carry forward
            String stockParam = ctx.queryParam("stock_number");
            String catParam = ctx.queryParam("category");
            String mfgParam = ctx.queryParam("manufacturer");
            String modParam = ctx.queryParam("model_number");
            String attrNameParam = ctx.queryParam("attr_name");
            String attrValParam = ctx.queryParam("attr_val");
            String compParam = ctx.queryParam("compatible_with");

            // Calculate Cart Size for Header
            int cartCount = 0;
            try (Connection conn = getConnection();
                 PreparedStatement pstmt = conn.prepareStatement("SELECT SUM(Quantity) AS TotalItems FROM Cart_Item WHERE Customer_Identifier = ?")) {
                pstmt.setString(1, customerId);
                ResultSet rs = pstmt.executeQuery();
                if (rs.next()) cartCount = rs.getInt("TotalItems");
            } catch (Exception e) {}

            StringBuilder htmlResponse = new StringBuilder();
            htmlResponse.append("<html><body style='font-family: Arial; max-width: 900px; margin: 40px auto;'>");
            
            // Header with Cart Button
            htmlResponse.append("<div style='display: flex; justify-content: space-between; align-items: center; border-bottom: 2px solid #ccc; padding-bottom: 10px; margin-bottom: 20px;'>");
            htmlResponse.append("  <h2 style='margin:0;'>Search Results</h2>");
            htmlResponse.append("  <a href='/cart?customer_id=").append(customerId).append("' style='background: #28a745; color: white; padding: 8px 15px; text-decoration: none; border-radius: 4px;'>Cart (").append(cartCount).append(")</a>");            htmlResponse.append("</div>");

            htmlResponse.append("<a href='/?customer_id=").append(customerId).append("'>&larr; Back to Search</a><br><br>");
            htmlResponse.append("<table border='1' cellpadding='10' style='border-collapse: collapse; width: 100%;'>");
            htmlResponse.append("<tr style='background-color: #f2f2f2;'><th>Stock #</th><th>Item</th><th>Specs & Attributes</th><th>Compatible Subs</th><th>Warranty</th><th>Price</th><th>Action</th></tr>");

            try (Connection conn = getConnection()) {
                StringBuilder sql = new StringBuilder(
                    "SELECT c.Stock_Number, c.Manufacturer, c.Model_Number, c.Warranty, c.Price, " +
                    "(SELECT LISTAGG(Attribute_Name || ': ' || Attribute_Value, '<br>') WITHIN GROUP (ORDER BY Attribute_Name) FROM Product_Attribute WHERE Stock_Number = c.Stock_Number) AS Attributes, " +
                    "(SELECT LISTAGG(Substitute_Stock_Number, ', ') WITHIN GROUP (ORDER BY Substitute_Stock_Number) FROM Compatibility WHERE Replaced_Stock_Number = c.Stock_Number) AS Substitutes " +
                    "FROM Catalog c WHERE 1=1"
                );
                
                List<Object> params = new ArrayList<>();

                if (stockParam != null && !stockParam.trim().isEmpty()) {
                    sql.append(" AND UPPER(c.Stock_Number) = UPPER(?)");
                    params.add(stockParam.trim());
                }
                if (catParam != null && !catParam.trim().isEmpty()) {
                    sql.append(" AND LOWER(c.Category) LIKE LOWER(?)");
                    params.add("%" + catParam.trim() + "%"); 
                }
                if (mfgParam != null && !mfgParam.trim().isEmpty()) {
                    sql.append(" AND LOWER(c.Manufacturer) LIKE LOWER(?)");
                    params.add("%" + mfgParam.trim() + "%");
                }
                if (modParam != null && !modParam.trim().isEmpty()) {
                    sql.append(" AND LOWER(c.Model_Number) LIKE LOWER(?)");
                    params.add("%" + modParam.trim() + "%");
                }
                
                if (attrNameParam != null && !attrNameParam.trim().isEmpty() && attrValParam != null && !attrValParam.trim().isEmpty()) {
                    sql.append(" AND EXISTS (SELECT 1 FROM Product_Attribute pa WHERE pa.Stock_Number = c.Stock_Number AND LOWER(pa.Attribute_Name) = LOWER(?) AND LOWER(pa.Attribute_Value) LIKE LOWER(?))");
                    params.add(attrNameParam.trim());
                    params.add("%" + attrValParam.trim() + "%");
                } else if (attrNameParam != null && !attrNameParam.trim().isEmpty()) {
                    sql.append(" AND EXISTS (SELECT 1 FROM Product_Attribute pa WHERE pa.Stock_Number = c.Stock_Number AND LOWER(pa.Attribute_Name) = LOWER(?))");
                    params.add(attrNameParam.trim());
                } else if (attrValParam != null && !attrValParam.trim().isEmpty()) {
                    sql.append(" AND EXISTS (SELECT 1 FROM Product_Attribute pa WHERE pa.Stock_Number = c.Stock_Number AND LOWER(pa.Attribute_Value) LIKE LOWER(?))");
                    params.add("%" + attrValParam.trim() + "%");
                }

                if (compParam != null && !compParam.trim().isEmpty()) {
                    sql.append(" AND EXISTS (SELECT 1 FROM Compatibility comp WHERE (comp.Replaced_Stock_Number = c.Stock_Number AND UPPER(comp.Substitute_Stock_Number) = UPPER(?)) OR (comp.Substitute_Stock_Number = c.Stock_Number AND UPPER(comp.Replaced_Stock_Number) = UPPER(?)))");
                    params.add(compParam.trim());
                    params.add(compParam.trim());
                }

                try (PreparedStatement pstmt = conn.prepareStatement(sql.toString())) {
                    for (int i = 0; i < params.size(); i++) {
                        pstmt.setObject(i + 1, params.get(i));
                    }
                    
                    ResultSet rs = pstmt.executeQuery();
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        String stockNum = rs.getString("Stock_Number");
                        String attributes = rs.getString("Attributes");
                        String substitutes = rs.getString("Substitutes");
                        
                        htmlResponse.append("<tr>")
                                    .append("<td><strong>").append(stockNum).append("</strong></td>")
                                    .append("<td>").append(rs.getString("Manufacturer")).append(" ").append(rs.getString("Model_Number")).append("</td>")
                                    .append("<td style='font-size: 14px;'>").append(attributes != null ? attributes : "<em>None</em>").append("</td>")
                                    .append("<td style='font-size: 14px; color: #dc3545;'>").append(substitutes != null ? substitutes : "<em>None</em>").append("</td>")
                                    .append("<td>").append(rs.getInt("Warranty")).append(" mo</td>")
                                    .append("<td><strong>$").append(String.format("%.2f", rs.getDouble("Price"))).append("</strong></td>")
                                    .append("<td>")
                                    // Add to Cart Button (Submits back to Search page or Cart Logic)
                                    .append("<form action='/add-to-cart' method='get' style='margin:0;'>")
                                    .append("<input type='hidden' name='stock_number' value='").append(stockNum).append("'>")
                                    .append("<input type='hidden' name='customer_id' value='").append(customerId).append("'>")
                                    // Hidden fields to keep the user on the same search results page!
                                    .append("<input type='hidden' name='category' value='").append(catParam != null ? catParam : "").append("'>")
                                    .append("<input type='hidden' name='manufacturer' value='").append(mfgParam != null ? mfgParam : "").append("'>")
                                    .append("<button type='submit' style='background: #007bff; color: white; border: none; padding: 6px 12px; border-radius: 4px; cursor: pointer;'>Add to Cart</button>")
                                    .append("</form>")
                                    .append("</td>")
                                    .append("</tr>");
                    }
                    if (!found) htmlResponse.append("<tr><td colspan='7' style='text-align:center;'>No items found matching your criteria.</td></tr>");
                }
            } catch (Exception e) {
                htmlResponse.append("<tr><td colspan='7' style='color:red;'>Database Error: ").append(e.getMessage()).append("</td></tr>");
            }
            htmlResponse.append("</table></body></html>");
            ctx.html(htmlResponse.toString()); 
        });

        // ==========================================
        // 2. SHOPPING CART & CHECKOUT (DATABASE VERSION)
        // ==========================================
        
        app.get("/add-to-cart", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            String stockNumber = ctx.queryParam("stock_number");

            // 1. Verify Inventory with eDEPOT before allowing the addition
            boolean inStock = false;
            try {
                java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:7071/api/inventory?stock_number=" + stockNumber))
                        .GET().build();
                java.net.http.HttpResponse<String> resp = java.net.http.HttpClient.newHttpClient()
                        .send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
                
                // Simple regex to extract quantity from JSON without needing Jackson/Gson dependencies
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"quantity\":\\s*(\\d+)").matcher(resp.body());
                if (resp.statusCode() == 200 && m.find() && Integer.parseInt(m.group(1)) > 0) {
                    inStock = true;
                }
            } catch (Exception e) {
                System.err.println("Failed to reach eDEPOT for stock check: " + e.getMessage());
            }

            if (!inStock) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Item Out of Stock</h2><p>Cannot add " + stockNumber + " to your cart at this time.</p><a href='/?customer_id=" + customerId + "'>Back to Store</a></body></html>");
                return;
            }

            // 2. Atomic UPSERT using Oracle MERGE to prevent Race Conditions
            try (Connection conn = getConnection()) {
                String mergeQuery = 
                    "MERGE INTO Cart_Item t " +
                    "USING (SELECT ? AS cid, ? AS sn FROM dual) s " +
                    "ON (t.Customer_Identifier = s.cid AND t.Stock_Number = s.sn) " +
                    "WHEN MATCHED THEN UPDATE SET t.Quantity = t.Quantity + 1 " +
                    "WHEN NOT MATCHED THEN INSERT (Customer_Identifier, Stock_Number, Quantity) VALUES (s.cid, s.sn, 1)";
                    
                try (PreparedStatement mergeStmt = conn.prepareStatement(mergeQuery)) {
                    mergeStmt.setString(1, customerId);
                    mergeStmt.setString(2, stockNumber);
                    mergeStmt.executeUpdate();
                }
            } catch (Exception e) { 
                e.printStackTrace(); 
            }

            // Redirect logic remains the same
            String catParam = ctx.queryParam("category");
            String mfgParam = ctx.queryParam("manufacturer");
            StringBuilder redirectUrl = new StringBuilder("/search?customer_id=").append(customerId);
            boolean hasSearch = false;
            if (catParam != null && !catParam.isEmpty()) { redirectUrl.append("&category=").append(catParam); hasSearch = true; }
            if (mfgParam != null && !mfgParam.isEmpty()) { redirectUrl.append("&manufacturer=").append(mfgParam); hasSearch = true; }
            
            ctx.redirect(hasSearch ? redirectUrl.toString() : "/?customer_id=" + customerId);
        });


        app.get("/cart", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            if (customerId == null) { ctx.redirect("/login"); return; }

            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family: Arial; max-width: 800px; margin: 40px auto; padding: 20px; border: 1px solid #ccc; border-radius: 10px;'>");
            html.append("<h2>Your Shopping Cart</h2>");
            html.append("<a href='/?customer_id=").append(customerId).append("'>&larr; Continue Shopping</a><br><br>");
            html.append("<table border='1' cellpadding='10' style='border-collapse: collapse; width: 100%;'>");
            // Added the Action column header
            html.append("<tr style='background-color: #f2f2f2;'><th>Stock #</th><th>Item</th><th>Qty</th><th>Unit Price</th><th>Subtotal</th><th>Action</th></tr>");

            double cartTotal = 0;
            boolean hasItems = false;

            try (Connection conn = getConnection()) {
                String query = "SELECT ci.Stock_Number, c.Manufacturer, c.Model_Number, c.Price, ci.Quantity " +
                               "FROM Cart_Item ci JOIN Catalog c ON ci.Stock_Number = c.Stock_Number " +
                               "WHERE ci.Customer_Identifier = ?";
                try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                    pstmt.setString(1, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    
                    while (rs.next()) {
                        hasItems = true;
                        String stockNum = rs.getString("Stock_Number");
                        int qty = rs.getInt("Quantity");
                        double price = rs.getDouble("Price");
                        double subtotal = price * qty;
                        cartTotal += subtotal;

                        html.append("<tr>")
                            .append("<td>").append(stockNum).append("</td>")
                            .append("<td>").append(rs.getString("Manufacturer")).append(" ").append(rs.getString("Model_Number")).append("</td>")
                            .append("<td>").append(qty).append("</td>")
                            .append("<td>$").append(String.format("%.2f", price)).append("</td>")
                            .append("<td><strong>$").append(String.format("%.2f", subtotal)).append("</strong></td>")
                            .append("<td>")
                            // The new Remove Item form
                            .append("<form action='/remove-from-cart' method='post' style='margin:0;'>")
                            .append("<input type='hidden' name='stock_number' value='").append(stockNum).append("'>")
                            .append("<input type='hidden' name='customer_id' value='").append(customerId).append("'>")
                            .append("<button type='submit' style='background: #dc3545; color: white; border: none; padding: 6px 12px; border-radius: 4px; cursor: pointer;'>Remove</button>")
                            .append("</form>")
                            .append("</td>")
                            .append("</tr>");
                    }
                }
            } catch (Exception e) {
                html.append("<tr><td colspan='6'>Error: ").append(e.getMessage()).append("</td></tr>");
            }

            if (!hasItems) {
                html.append("<tr><td colspan='6' style='text-align:center;'>Your cart is empty.</td></tr>");
            }

            html.append("</table>");
            
            if (hasItems) {
                html.append("<h3 style='text-align: right;'>Estimated Total (Pre-Discount): $").append(String.format("%.2f", cartTotal)).append("</h3>");
                html.append("<div style='text-align: right; margin-top: 20px;'>");
                html.append("  <form action='/checkout' method='get'>");
                html.append("    <input type='hidden' name='customer_id' value='").append(customerId).append("'>");
                html.append("    <button type='submit' style='background: #28a745; color: white; border: none; padding: 10px 20px; font-size: 16px; border-radius: 4px; cursor: pointer;'>Complete Purchase</button>");
                html.append("  </form>");
                html.append("</div>");
            }

            html.append("</body></html>");
            ctx.html(html.toString());
        });

        // The new Delete Logic Route
        app.post("/remove-from-cart", ctx -> {
            String customerId = ctx.formParam("customer_id");
            String stockNumber = ctx.formParam("stock_number");

            try (Connection conn = getConnection()) {
                String deleteQuery = "DELETE FROM Cart_Item WHERE Customer_Identifier = ? AND Stock_Number = ?";
                try (PreparedStatement pstmt = conn.prepareStatement(deleteQuery)) {
                    pstmt.setString(1, customerId);
                    pstmt.setString(2, stockNumber);
                    pstmt.executeUpdate();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }

            // Instantly redirect back to the cart to show the updated list
            ctx.redirect("/cart?customer_id=" + customerId);
        });



        // ==========================================
        // CHECKOUT ROUTE (eMART -> eDEPOT Integration)
        // ==========================================
        app.get("/checkout", ctx -> {
            String customerId = ctx.queryParam("customer_id");

            StringBuilder htmlResponse = new StringBuilder();
            htmlResponse.append("<html><body style='font-family: Arial; max-width: 600px; margin: 40px auto; border: 1px solid #ccc; padding: 20px; border-radius: 10px;'>");

            Connection conn = null;
            try {
                conn = getConnection();
                conn.setAutoCommit(false);   // Hold eMART writes until eDEPOT accepts the order.

                // 0. Snapshot the cart (and lock in current prices).
                List<String[]> cartItems = new ArrayList<>();   // {stock_number, quantity, base_price}
                String selectCart = "SELECT ci.Stock_Number, ci.Quantity, c.Price FROM Cart_Item ci JOIN Catalog c ON ci.Stock_Number = c.Stock_Number WHERE ci.Customer_Identifier = ?";
                try (PreparedStatement selStmt = conn.prepareStatement(selectCart)) {
                    selStmt.setString(1, customerId);
                    ResultSet rs = selStmt.executeQuery();
                    while (rs.next()) {
                        cartItems.add(new String[]{ rs.getString("Stock_Number"), String.valueOf(rs.getInt("Quantity")), String.valueOf(rs.getDouble("Price")) });
                    }
                }

                if (cartItems.isEmpty()) {
                    htmlResponse.append("<h2 style='color:red;'>Cart is Empty!</h2><a href='/?customer_id=").append(customerId).append("'>Go back to store</a></body></html>");
                    ctx.html(htmlResponse.toString());
                    return;
                }

                // 1. Generate order number.
                String orderNumber = "ERROR";
                try (PreparedStatement pstmt = conn.prepareStatement("SELECT 'ORD-' || order_seq.NEXTVAL FROM dual")) {
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) orderNumber = rs.getString(1);
                }

                // 2. Resolve customer tier discount.
                String status = "New";
                try (PreparedStatement pstmt = conn.prepareStatement("SELECT Status FROM Customer WHERE Customer_Identifier = ?")) {
                    pstmt.setString(1, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) status = rs.getString("Status");
                }
                double discountPercent = 0.0;
                double shippingPercent = 0.0;
                double freeShipThreshold = 0.0;
                try (PreparedStatement pstmt = conn.prepareStatement(
                        "SELECT Gold_Discount, Silver_Discount, Green_Discount, New_Discount, " +
                        "Gold_Shipping, Silver_Shipping, Green_Shipping, New_Shipping, Free_Shipping_Threshold " +
                        "FROM Store_Policy WHERE Policy_ID = 1")) {
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) {
                        freeShipThreshold = rs.getDouble("Free_Shipping_Threshold");
                        if ("Gold".equalsIgnoreCase(status)) {
                            discountPercent = rs.getDouble("Gold_Discount");
                            shippingPercent = rs.getDouble("Gold_Shipping");
                        } else if ("Silver".equalsIgnoreCase(status)) {
                            discountPercent = rs.getDouble("Silver_Discount");
                            shippingPercent = rs.getDouble("Silver_Shipping");
                        } else if ("Green".equalsIgnoreCase(status)) {
                            discountPercent = rs.getDouble("Green_Discount");
                            shippingPercent = rs.getDouble("Green_Shipping");
                        } else if ("New".equalsIgnoreCase(status)) {
                            discountPercent = rs.getDouble("New_Discount");
                            shippingPercent = rs.getDouble("New_Shipping");
                        }
                    }
                }

                // 3. Ask eDEPOT to FILL the order (verify + deduct + replenishment) before committing.
                StringBuilder body = new StringBuilder("order_number=").append(java.net.URLEncoder.encode(orderNumber, "UTF-8"));
                for (String[] item : cartItems) {
                    body.append("&stock_number=").append(java.net.URLEncoder.encode(item[0], "UTF-8"));
                    body.append("&quantity=").append(item[1]);
                }
                java.net.http.HttpClient httpClient = java.net.http.HttpClient.newHttpClient();
                java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:7071/api/order/fill"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body.toString()))
                        .build();
                java.net.http.HttpResponse<String> edepotResp = httpClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
                if (edepotResp.statusCode() != 200) {
                    throw new Exception("eDEPOT could not fill the order: " + edepotResp.body());
                }

                // 4. Compute goods subtotal (after discount) and the shipping & handling fee.
                //    Per §2.3: 10% S&H, waived if the goods subtotal exceeds the threshold OR the
                //    customer is new. (New_Shipping is also 0 in policy, so this is doubly safe.)
                double goodsSubtotal = 0;
                for (String[] item : cartItems) {
                    double basePrice = Double.parseDouble(item[2]);
                    int qty = Integer.parseInt(item[1]);
                    goodsSubtotal += (basePrice - basePrice * (discountPercent / 100.0)) * qty;
                }
                boolean shipWaived = "New".equalsIgnoreCase(status) || goodsSubtotal > freeShipThreshold;
                double shippingFee = shipWaived ? 0.0 : goodsSubtotal * (shippingPercent / 100.0);
                double orderGrandTotal = goodsSubtotal + shippingFee;

                // 5. eDEPOT accepted — record the order (with its S&H fee) in eMART.
                try (PreparedStatement pstmt = conn.prepareStatement("INSERT INTO Customer_Order (Order_Number, Order_Timestamp, Customer_Identifier, Shipping_Fee) VALUES (?, SYSDATE, ?, ?)")) {
                    pstmt.setString(1, orderNumber);
                    pstmt.setString(2, customerId);
                    pstmt.setDouble(3, shippingFee);
                    pstmt.executeUpdate();
                }

                htmlResponse.append("<h2 style='color: #28a745; text-align: center;'>Checkout Successful!</h2>");
                htmlResponse.append("<p><strong>Order Number:</strong> ").append(orderNumber).append("</p>");
                htmlResponse.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; margin-bottom: 20px;'>");
                htmlResponse.append("<tr style='background-color: #f2f2f2;'><th>Stock #</th><th>Qty</th><th>Final Unit Price</th><th>Line Total</th></tr>");

                String insertContains = "INSERT INTO Contains (Order_Number, Stock_Number, Quantity, Sold_Price) VALUES (?, ?, ?, ?)";
                try (PreparedStatement insStmt = conn.prepareStatement(insertContains)) {
                    for (String[] item : cartItems) {
                        String stockNum = item[0];
                        int qty = Integer.parseInt(item[1]);
                        double basePrice = Double.parseDouble(item[2]);

                        double finalSoldPrice = basePrice - basePrice * (discountPercent / 100.0);
                        double lineTotal = finalSoldPrice * qty;

                        insStmt.setString(1, orderNumber);
                        insStmt.setString(2, stockNum);
                        insStmt.setInt(3, qty);
                        insStmt.setDouble(4, finalSoldPrice);
                        insStmt.executeUpdate();

                        htmlResponse.append("<tr>")
                                    .append("<td>").append(stockNum).append("</td>")
                                    .append("<td>").append(qty).append("</td>")
                                    .append("<td>$").append(String.format("%.2f", finalSoldPrice)).append("</td>")
                                    .append("<td><strong>$").append(String.format("%.2f", lineTotal)).append("</strong></td>")
                                    .append("</tr>");
                    }
                }

                htmlResponse.append("</table>");
                htmlResponse.append("<p style='text-align: right; color: #28a745;'><strong>Discount Applied:</strong> ").append(status).append(" Tier (").append(discountPercent).append("%)</p>");
                htmlResponse.append("<p style='text-align: right;'>Goods Subtotal: $").append(String.format("%.2f", goodsSubtotal)).append("</p>");
                if (shipWaived) {
                    htmlResponse.append("<p style='text-align: right; color: #6c757d;'>Shipping &amp; Handling: <strong>WAIVED</strong></p>");
                } else {
                    htmlResponse.append("<p style='text-align: right;'>Shipping &amp; Handling (").append(String.format("%.0f", shippingPercent)).append("%): $").append(String.format("%.2f", shippingFee)).append("</p>");
                }
                htmlResponse.append("<h3 style='text-align: right;'>Grand Total: $").append(String.format("%.2f", orderGrandTotal)).append("</h3>");

                // 5. Clear the cart.
                try (PreparedStatement delStmt = conn.prepareStatement("DELETE FROM Cart_Item WHERE Customer_Identifier = ?")) {
                    delStmt.setString(1, customerId);
                    delStmt.executeUpdate();
                }

                // 6. Auto-update the customer's tier from their last three purchases (this one included).
                String newStatus = recomputeStatus(conn, customerId);
                htmlResponse.append("<p style='text-align:center;color:#0c5460;'>Your customer status is now: <strong>").append(newStatus).append("</strong></p>");

                conn.commit();

                // Surface any replenishment orders eDEPOT raised while filling this order.
                // Detect a non-empty replenishment_orders array rather than a specific ID prefix.
                if (edepotResp.body() != null && edepotResp.body().contains("\"replenishment_orders\":[")
                        && !edepotResp.body().contains("\"replenishment_orders\":[]")) {
                    htmlResponse.append("<p style='text-align:center;color:#856404;background:#fff3cd;padding:8px;border-radius:4px;'>eDEPOT raised a replenishment order for low-stock items.</p>");
                }

                htmlResponse.append("<div style='text-align: center; margin-top: 30px;'><a href='/?customer_id=").append(customerId).append("' style='text-decoration: none; color: white; background: #007bff; padding: 10px 20px; border-radius: 4px;'>Return to Store</a></div>");

            } catch (Exception e) {
                if (conn != null) try { conn.rollback(); } catch (Exception ignore) {}
                htmlResponse.append("<h2 style='color: red;'>Transaction Failed</h2><p>").append(e.getMessage()).append("</p>");
                htmlResponse.append("<div style='text-align: center; margin-top: 30px;'><a href='/cart?customer_id=").append(customerId).append("' style='text-decoration: none; color: white; background: #6c757d; padding: 10px 20px; border-radius: 4px;'>Back to Cart</a></div>");
            } finally {
                if (conn != null) try { conn.close(); } catch (Exception ignore) {}
            }

            htmlResponse.append("</body></html>");
            ctx.html(htmlResponse.toString());
        });


        // ==========================================
        // 2b. ORDER HISTORY (Display & Re-run previous orders)
        // ==========================================

        // List the logged-in customer's past orders, plus a lookup-by-order-number form.
        app.get("/orders", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            if (customerId == null || customerId.isEmpty()) { ctx.redirect("/login"); return; }

            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family: Arial; max-width: 800px; margin: 40px auto; padding: 20px; border: 1px solid #ccc; border-radius: 10px;'>");
            html.append("<h2>Your Order History</h2>");
            html.append("<a href='/?customer_id=").append(customerId).append("'>&larr; Continue Shopping</a><br><br>");

            // Display a previous order "for the given order number".
            html.append("<form action='/order' method='get' style='margin-bottom:20px;'>");
            html.append("<input type='hidden' name='customer_id' value='").append(customerId).append("'>");
            html.append("<input type='text' name='order_number' placeholder='Enter Order # (e.g. ORD-10001)' style='padding:8px;width:60%;'>");
            html.append("<button type='submit' style='padding:8px 15px;background:#007bff;color:white;border:none;border-radius:4px;cursor:pointer;'>View Order</button>");
            html.append("</form>");

            html.append("<table border='1' cellpadding='10' style='border-collapse: collapse; width: 100%;'>");
            html.append("<tr style='background-color: #f2f2f2;'><th>Order #</th><th>Date</th><th>Items</th><th>Order Total</th><th>Action</th></tr>");

            try (Connection conn = getConnection()) {
                String query =
                    "SELECT o.Order_Number, o.Order_Timestamp, o.Shipping_Fee, " +
                    "NVL(SUM(c.Sold_Price * c.Quantity), 0) AS Goods, NVL(SUM(c.Quantity), 0) AS Items " +
                    "FROM Customer_Order o LEFT JOIN Contains c ON o.Order_Number = c.Order_Number " +
                    "WHERE o.Customer_Identifier = ? " +
                    "GROUP BY o.Order_Number, o.Order_Timestamp, o.Shipping_Fee " +
                    "ORDER BY o.Order_Timestamp DESC";
                try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                    pstmt.setString(1, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    boolean has = false;
                    while (rs.next()) {
                        has = true;
                        String ordNum = rs.getString("Order_Number");
                        double total = rs.getDouble("Goods") + rs.getDouble("Shipping_Fee");
                        html.append("<tr>")
                            .append("<td><strong>").append(ordNum).append("</strong></td>")
                            .append("<td>").append(rs.getDate("Order_Timestamp")).append("</td>")
                            .append("<td>").append(rs.getInt("Items")).append("</td>")
                            .append("<td>$").append(String.format("%.2f", total)).append("</td>")
                            .append("<td>")
                            .append("<a href='/order?customer_id=").append(customerId).append("&order_number=").append(ordNum)
                            .append("' style='color:#007bff;text-decoration:none;margin-right:10px;'>View</a>")
                            .append("<a href='/rerun?customer_id=").append(customerId).append("&order_number=").append(ordNum)
                            .append("' style='background:#28a745;color:white;padding:5px 10px;text-decoration:none;border-radius:4px;'>Re-run</a>")
                            .append("</td></tr>");
                    }
                    if (!has) html.append("<tr><td colspan='5' style='text-align:center;'>No previous orders.</td></tr>");
                }
            } catch (Exception e) {
                html.append("<tr><td colspan='5' style='color:red;'>Error: ").append(e.getMessage()).append("</td></tr>");
            }
            html.append("</table></body></html>");
            ctx.html(html.toString());
        });

        // Display a single previous order's details (scoped to the logged-in customer).
        app.get("/order", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            String orderNumber = ctx.queryParam("order_number");
            if (customerId == null || customerId.isEmpty()) { ctx.redirect("/login"); return; }

            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family: Arial; max-width: 700px; margin: 40px auto; padding: 20px; border: 1px solid #ccc; border-radius: 10px;'>");
            html.append("<a href='/orders?customer_id=").append(customerId).append("'>&larr; Back to Order History</a><br><br>");

            if (orderNumber == null || orderNumber.trim().isEmpty()) {
                html.append("<h2 style='color:red;'>Please provide an order number.</h2></body></html>");
                ctx.html(html.toString());
                return;
            }
            orderNumber = orderNumber.trim();

            try (Connection conn = getConnection()) {
                String ts = null;
                double shipFee = 0;
                boolean found = false;
                try (PreparedStatement pstmt = conn.prepareStatement(
                        "SELECT Order_Timestamp, Shipping_Fee FROM Customer_Order WHERE Order_Number = ? AND Customer_Identifier = ?")) {
                    pstmt.setString(1, orderNumber);
                    pstmt.setString(2, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) {
                        found = true;
                        ts = String.valueOf(rs.getTimestamp("Order_Timestamp"));
                        shipFee = rs.getDouble("Shipping_Fee");
                    }
                }
                if (!found) {
                    html.append("<h2 style='color:red;'>Order ").append(orderNumber).append(" not found.</h2></body></html>");
                    ctx.html(html.toString());
                    return;
                }

                html.append("<h2>Order ").append(orderNumber).append("</h2>");
                html.append("<p><strong>Date:</strong> ").append(ts).append("</p>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%;'>");
                html.append("<tr style='background-color:#f2f2f2;'><th>Stock #</th><th>Item</th><th>Qty</th><th>Sold Price</th><th>Line Total</th></tr>");

                double goods = 0;
                String q = "SELECT c.Stock_Number, cat.Manufacturer, cat.Model_Number, c.Quantity, c.Sold_Price " +
                           "FROM Contains c JOIN Catalog cat ON c.Stock_Number = cat.Stock_Number WHERE c.Order_Number = ?";
                try (PreparedStatement pstmt = conn.prepareStatement(q)) {
                    pstmt.setString(1, orderNumber);
                    ResultSet rs = pstmt.executeQuery();
                    while (rs.next()) {
                        int qty = rs.getInt("Quantity");
                        double sold = rs.getDouble("Sold_Price");
                        double line = qty * sold;
                        goods += line;
                        html.append("<tr>")
                            .append("<td>").append(rs.getString("Stock_Number")).append("</td>")
                            .append("<td>").append(rs.getString("Manufacturer")).append(" ").append(rs.getString("Model_Number")).append("</td>")
                            .append("<td>").append(qty).append("</td>")
                            .append("<td>$").append(String.format("%.2f", sold)).append("</td>")
                            .append("<td><strong>$").append(String.format("%.2f", line)).append("</strong></td>")
                            .append("</tr>");
                    }
                }
                html.append("</table>");
                html.append("<p style='text-align:right;'>Goods Subtotal: $").append(String.format("%.2f", goods)).append("</p>");
                html.append("<p style='text-align:right;'>Shipping &amp; Handling: $").append(String.format("%.2f", shipFee)).append("</p>");
                html.append("<h3 style='text-align:right;'>Order Total: $").append(String.format("%.2f", goods + shipFee)).append("</h3>");
                html.append("<div style='text-align:right;margin-top:20px;'><a href='/rerun?customer_id=").append(customerId)
                    .append("&order_number=").append(orderNumber)
                    .append("' style='background:#28a745;color:white;padding:10px 20px;text-decoration:none;border-radius:4px;'>Re-run This Order</a></div>");
            } catch (Exception e) {
                html.append("<p style='color:red;'>Error: ").append(e.getMessage()).append("</p>");
            }
            html.append("</body></html>");
            ctx.html(html.toString());
        });

        // Re-run a previous order: copy its items into the cart, then review & check out
        // (so current prices, discounts, stock levels and replenishment all apply afresh).
        app.get("/rerun", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            String orderNumber = ctx.queryParam("order_number");
            if (customerId == null || customerId.isEmpty()) { ctx.redirect("/login"); return; }

            try (Connection conn = getConnection()) {
                // Confirm the order exists and belongs to this customer.
                boolean owns = false;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT 1 FROM Customer_Order WHERE Order_Number = ? AND Customer_Identifier = ?")) {
                    ps.setString(1, orderNumber);
                    ps.setString(2, customerId);
                    if (ps.executeQuery().next()) owns = true;
                }
                if (!owns) {
                    ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Order not found.</h2><a href='/orders?customer_id=" + customerId + "'>Back to Order History</a></body></html>");
                    return;
                }

                // Snapshot the order's items, then add each to the cart (merge quantities).
                List<String[]> items = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement("SELECT Stock_Number, Quantity FROM Contains WHERE Order_Number = ?")) {
                    ps.setString(1, orderNumber);
                    ResultSet rs = ps.executeQuery();
                    while (rs.next()) {
                        items.add(new String[]{ rs.getString("Stock_Number"), String.valueOf(rs.getInt("Quantity")) });
                    }
                }
                for (String[] item : items) {
                    String upd = "UPDATE Cart_Item SET Quantity = Quantity + ? WHERE Customer_Identifier = ? AND Stock_Number = ?";
                    try (PreparedStatement u = conn.prepareStatement(upd)) {
                        u.setInt(1, Integer.parseInt(item[1]));
                        u.setString(2, customerId);
                        u.setString(3, item[0]);
                        if (u.executeUpdate() == 0) {
                            try (PreparedStatement i = conn.prepareStatement(
                                    "INSERT INTO Cart_Item (Customer_Identifier, Stock_Number, Quantity) VALUES (?, ?, ?)")) {
                                i.setString(1, customerId);
                                i.setString(2, item[0]);
                                i.setInt(3, Integer.parseInt(item[1]));
                                i.executeUpdate();
                            }
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }

            // Send the customer to the cart to review and complete the re-run.
            ctx.redirect("/cart?customer_id=" + customerId);
        });

        // ==========================================
        // 3. MANAGER INTERFACE
        // ==========================================

        app.get("/manager", ctx -> {
            String customerId = ctx.queryParam("customer_id");
            if (customerId == null || customerId.isEmpty()) { ctx.redirect("/login"); return; }
            
            // Verify manager access, and load the current store policy so the editable
            // Store Policy form below can be pre-filled with the live values.
            double goldDisc = 10, silverDisc = 5, greenDisc = 0, newDisc = 10;
            double goldShip = 10, silverShip = 10, greenShip = 10, newShip = 0;
            double freeShipThresh = 100;
            try (Connection conn = getConnection()) {
                try (PreparedStatement pstmt = conn.prepareStatement("SELECT Manager FROM Customer WHERE Customer_Identifier = ?")) {
                    pstmt.setString(1, customerId);
                    ResultSet rs = pstmt.executeQuery();
                    if (!rs.next() || rs.getInt("Manager") == 0) {
                        ctx.redirect("/?customer_id=" + customerId);
                        return;
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT Gold_Discount, Silver_Discount, Green_Discount, New_Discount, " +
                        "Gold_Shipping, Silver_Shipping, Green_Shipping, New_Shipping, Free_Shipping_Threshold " +
                        "FROM Store_Policy WHERE Policy_ID = 1")) {
                    ResultSet rs = ps.executeQuery();
                    if (rs.next()) {
                        goldDisc = rs.getDouble("Gold_Discount");
                        silverDisc = rs.getDouble("Silver_Discount");
                        greenDisc = rs.getDouble("Green_Discount");
                        newDisc = rs.getDouble("New_Discount");
                        goldShip = rs.getDouble("Gold_Shipping");
                        silverShip = rs.getDouble("Silver_Shipping");
                        greenShip = rs.getDouble("Green_Shipping");
                        newShip = rs.getDouble("New_Shipping");
                        freeShipThresh = rs.getDouble("Free_Shipping_Threshold");
                    }
                }
            } catch (Exception e) { e.printStackTrace(); }

            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family: Arial, sans-serif; max-width: 900px; margin: 40px auto; padding: 20px; border: 1px solid #333; border-radius: 10px; background-color: #f8f9fa;'>");
            html.append("<h2 style='color: #333;'>eMART Manager Control Panel</h2>");
            html.append("<a href='/?customer_id=").append(customerId).append("' style='text-decoration: none; color: #007bff;'>&larr; Back to Store Home</a><hr>");

            html.append("<div style='display: flex; gap: 20px; margin-bottom: 20px; align-items: stretch;'>");

            // Left Column
            html.append("<div style='flex: 1; display: flex; flex-direction: column; gap: 20px;'>");

            html.append("<div style='background: white; padding: 15px; border: 1px solid #ccc; border-radius: 8px;'>");
            html.append("<h3>Manage Customer Status</h3>");
            html.append("<form action='/manager/update-status' method='post'>");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <input type='text' name='customer_id' required placeholder='Customer ID (e.g. CUST01)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'><br>");
            html.append("  <select name='new_status' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("    <option value='New'>New</option>");
            html.append("    <option value='Green'>Green</option>");
            html.append("    <option value='Silver'>Silver</option>");
            html.append("    <option value='Gold'>Gold</option>");
            html.append("  </select><br>");
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #ffc107; color: black; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;'>Update Tier Status</button>");
            html.append("</form>");
            html.append("<form action='/manager/auto-status' method='post' style='margin-top:10px;'>");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #17a2b8; color: white; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;' title='Recompute every customer&#39;s tier from the total of their last 3 purchases'>Auto-Recompute All (from last 3 purchases)</button>");
            html.append("</form></div>");

            html.append("<div style='background: white; padding: 15px; border: 1px solid #ccc; border-radius: 8px;'>");
            html.append("<h3>Send Order to Manufacturer</h3>");
            html.append("<form action='/manager/manufacturer-order' method='post'>");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <input type='text' name='company_name' required placeholder='Shipping Company (e.g. FedEx)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("  <input type='text' name='manufacturer' required placeholder='Manufacturer (e.g. HP)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            for (int i = 0; i < 3; i++) {
                html.append("  <div style='display:flex; gap:6px; margin-bottom:6px;'>");
                html.append("    <input type='text' name='model_number' placeholder='Model #' style='flex:2; padding:5px; box-sizing: border-box;'>");
                html.append("    <input type='number' name='quantity' min='1' placeholder='Qty' style='flex:1; padding:5px; box-sizing: border-box;'>");
                html.append("  </div>");
            }
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #007bff; color: white; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;'>Generate Purchase Order</button>");
            html.append("</form></div>");

            html.append("<div style='background: white; padding: 15px; border: 1px solid #ccc; border-radius: 8px;'>");
            html.append("<h3>Transaction Maintenance</h3>");
            html.append("<p style='font-size:13px; color:#666;'>Delete sales transactions no longer needed for computing status. Keeps each customer's 3 most recent orders; all others are permanently removed.</p>");
            html.append("<form action='/manager/purge-transactions' method='post' onsubmit=\"return confirm('Permanently delete every order except each customer&#39;s last 3? This cannot be undone.');\">");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #dc3545; color: white; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;'>Purge Old Transactions</button>");
            html.append("</form></div>");

            // Store Policy — stacked under Transaction Maintenance so it shares the column's 20px gap
            html.append("<div style='background: white; padding: 15px; border: 1px solid #ccc; border-radius: 8px;'>");
            html.append("<h3>Store Policy</h3>");
            html.append("<p style='font-size:13px; color:#666;'>Discount &amp; shipping/handling rules applied at checkout. Percentages are 0&ndash;100; blank keeps the current value.</p>");
            html.append("<form action='/manager/update-policy' method='post'>");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <strong style='font-size:14px;'>Discount by Tier (%)</strong>");
            html.append("  <div style='display:flex; gap:6px; margin:6px 0 12px;'>");
            html.append("    <label style='flex:1;font-size:12px;'>Gold<input type='number' step='0.01' min='0' max='100' name='gold_discount' value='").append(String.format("%.2f", goldDisc)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("    <label style='flex:1;font-size:12px;'>Silver<input type='number' step='0.01' min='0' max='100' name='silver_discount' value='").append(String.format("%.2f", silverDisc)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("    <label style='flex:1;font-size:12px;'>Green<input type='number' step='0.01' min='0' max='100' name='green_discount' value='").append(String.format("%.2f", greenDisc)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("    <label style='flex:1;font-size:12px;'>New<input type='number' step='0.01' min='0' max='100' name='new_discount' value='").append(String.format("%.2f", newDisc)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("  </div>");
            html.append("  <strong style='font-size:14px;'>Shipping &amp; Handling by Tier (%)</strong>");
            html.append("  <div style='display:flex; gap:6px; margin:6px 0 12px;'>");
            html.append("    <label style='flex:1;font-size:12px;'>Gold<input type='number' step='0.01' min='0' max='100' name='gold_shipping' value='").append(String.format("%.2f", goldShip)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("    <label style='flex:1;font-size:12px;'>Silver<input type='number' step='0.01' min='0' max='100' name='silver_shipping' value='").append(String.format("%.2f", silverShip)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("    <label style='flex:1;font-size:12px;'>Green<input type='number' step='0.01' min='0' max='100' name='green_shipping' value='").append(String.format("%.2f", greenShip)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("    <label style='flex:1;font-size:12px;'>New<input type='number' step='0.01' min='0' max='100' name='new_shipping' value='").append(String.format("%.2f", newShip)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("  </div>");
            html.append("  <label style='display:block;font-size:12px;margin-bottom:12px;'>Free Shipping &amp; Handling Threshold ($)<input type='number' step='0.01' min='0' name='free_shipping_threshold' value='").append(String.format("%.2f", freeShipThresh)).append("' style='width:100%;padding:5px;box-sizing:border-box;'></label>");
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #6f42c1; color: white; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;'>Save Store Policy</button>");
            html.append("</form></div>");

            html.append("</div>"); // End of Left Column

            // Right Column
            html.append("<div style='flex: 1; display: flex; flex-direction: column; gap: 20px;'>");
            
            // flex:1 lets this card grow to fill the right column down to the left column's height;
            // the form below uses justify-content:space-between so its fields spread to absorb the slack.
            html.append("<div style='flex: 1; display: flex; flex-direction: column; background: white; padding: 15px; border: 1px solid #ccc; border-radius: 8px;'>");
            html.append("<h3>Update Catalog Listing</h3>");
            html.append("<p style='font-size:13px; color:#666;'>Set price, category, warranty, attributes, and compatibility.</p>");
            html.append("<form action='/manager/update-catalog' method='post' style='flex:1; display:flex; flex-direction:column; justify-content:space-between;'>");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <input type='text' name='stock_number' required placeholder='Stock # (e.g. AA00102)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("  <input type='number' step='0.01' name='price' placeholder='New Price' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("  <input type='text' name='category' placeholder='Category (e.g. Laptop)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("  <input type='number' name='warranty' min='0' placeholder='Warranty (months)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("  <div style='margin-bottom:10px;'>");
            html.append("    <strong style='font-size:14px; display:block; margin-bottom:8px;'>Attributes (Optional)</strong>");
            for (int i = 0; i < 3; i++) {
                html.append("    <div style='display:flex; gap:6px; margin-bottom:6px;'>");
                html.append("      <input type='text' name='attr_name' placeholder='Attribute Name' style='flex:1; padding:5px; box-sizing: border-box;'>");
                html.append("      <input type='text' name='attr_val' placeholder='Attribute Value' style='flex:1; padding:5px; box-sizing: border-box;'>");
                html.append("    </div>");
            }
            html.append("  </div>");
            html.append("  <div style='margin-bottom:10px;'>");
            html.append("    <strong style='font-size:14px; display:block; margin-bottom:8px;'>Compatible Substitutes (Optional)</strong>");
            for (int i = 0; i < 3; i++) {
                html.append("    <input type='text' name='comp_stock' placeholder='Substitute Stock # (e.g. AA00201)' style='width: 100%; margin-bottom: 6px; padding: 5px; box-sizing: border-box;'>");
            }
            html.append("  </div>");
            html.append("  <div style='margin-bottom:10px;'>");
            html.append("    <strong style='font-size:14px; display:block; margin-bottom:8px;'>Delete Attributes (Optional)</strong>");
            for (int i = 0; i < 3; i++) {
                html.append("    <input type='text' name='del_attr_name' placeholder='Attribute Name to Remove' style='width: 100%; margin-bottom: 6px; padding: 5px; box-sizing: border-box;'>");
            }
            html.append("  </div>");
            html.append("  <div style='margin-bottom:10px;'>");
            html.append("    <strong style='font-size:14px; display:block; margin-bottom:8px;'>Delete Compatible Substitutes (Optional)</strong>");
            for (int i = 0; i < 3; i++) {
                html.append("    <input type='text' name='del_comp_stock' placeholder='Substitute Stock # to Remove (e.g. AA00201)' style='width: 100%; margin-bottom: 6px; padding: 5px; box-sizing: border-box;'>");
            }
            html.append("  </div>");
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #28a745; color: white; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;'>Save Listing Details</button>");
            html.append("</form></div>");

            // Manager Access — stacked under Update Catalog Listing in the right column
            html.append("<div style='background: white; padding: 15px; border: 1px solid #ccc; border-radius: 8px;'>");
            html.append("<h3>Manager Access</h3>");
            html.append("<p style='font-size:13px; color:#666;'>Grant or revoke manager privileges for a customer by ID.</p>");
            html.append("<form action='/manager/update-manager-access' method='post'>");
            html.append("  <input type='hidden' name='manager_id' value='").append(customerId).append("'>");
            html.append("  <input type='text' name='customer_id' required placeholder='Customer ID (e.g. CUST01)' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("  <select name='is_manager' style='width: 100%; margin-bottom: 10px; padding: 5px; box-sizing: border-box;'>");
            html.append("    <option value='1'>Grant manager access</option>");
            html.append("    <option value='0'>Revoke manager access</option>");
            html.append("  </select>");
            html.append("  <button type='submit' style='width: 100%; padding: 8px; background: #fd7e14; color: white; border: none; border-radius: 4px; cursor: pointer; box-sizing: border-box;'>Update Access</button>");
            html.append("</form></div>");

            html.append("</div>"); // End of Right Column

            html.append("</div>"); // End of two-column row

            try (Connection conn = getConnection()) {

                html.append("<h3>Monthly Sales Summary</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color: #d1ecf1;'><th>Month</th><th>Total Orders</th><th>Total Revenue</th></tr>");
                
                String monthlyQuery = "SELECT TO_CHAR(o.Order_Timestamp, 'YYYY-MM') AS Sales_Month, " +
                                      "COUNT(DISTINCT o.Order_Number) AS Total_Orders, " +
                                      "SUM(c.Sold_Price * c.Quantity) AS Monthly_Revenue " +
                                      "FROM Customer_Order o JOIN Contains c ON o.Order_Number = c.Order_Number " +
                                      "GROUP BY TO_CHAR(o.Order_Timestamp, 'YYYY-MM') " +
                                      "ORDER BY Sales_Month DESC";
                try (PreparedStatement pstmt = conn.prepareStatement(monthlyQuery)) {
                    ResultSet rs = pstmt.executeQuery();
                    boolean hasData = false;
                    while (rs.next()) {
                        hasData = true;
                        html.append("<tr>")
                            .append("<td><strong>").append(rs.getString("Sales_Month")).append("</strong></td>")
                            .append("<td>").append(rs.getInt("Total_Orders")).append("</td>")
                            .append("<td><strong>$").append(String.format("%.2f", rs.getDouble("Monthly_Revenue"))).append("</strong></td>")
                            .append("</tr>");
                    }
                    if (!hasData) html.append("<tr><td colspan='3' style='text-align:center;'>No sales data available.</td></tr>");
                }
                html.append("</table>");
                html.append("<p style='margin-bottom:30px;'><a href='/manager/report?customer_id=").append(customerId).append("' style='background:#0c5460;color:white;padding:8px 15px;text-decoration:none;border-radius:4px;'>Detailed Monthly Report (per product / category / top customer)</a></p>");

                html.append("<h3>Recent Transactions</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color: #e9ecef;'><th>Order #</th><th>Date</th><th>Customer ID</th><th>Stock #</th><th>Qty</th><th>Sold Price</th></tr>");
                
                String salesQuery = "SELECT o.Order_Number, o.Order_Timestamp, o.Customer_Identifier, c.Stock_Number, c.Quantity, c.Sold_Price " +
                                    "FROM Customer_Order o JOIN Contains c ON o.Order_Number = c.Order_Number " +
                                    "ORDER BY o.Order_Timestamp DESC";
                try (PreparedStatement pstmt = conn.prepareStatement(salesQuery)) {
                    ResultSet rs = pstmt.executeQuery();
                    while (rs.next()) {
                        html.append("<tr>")
                            .append("<td>").append(rs.getString("Order_Number")).append("</td>")
                            .append("<td>").append(rs.getDate("Order_Timestamp")).append("</td>")
                            .append("<td>").append(rs.getString("Customer_Identifier")).append("</td>")
                            .append("<td>").append(rs.getString("Stock_Number")).append("</td>")
                            .append("<td>").append(rs.getInt("Quantity")).append("</td>")
                            .append("<td>$").append(rs.getDouble("Sold_Price")).append("</td>")
                            .append("</tr>");
                    }
                }
                html.append("</table>");

                html.append("<h3>Customer Registry</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color: #e9ecef;'><th>ID</th><th>Name</th><th>Email</th><th>Tier Status</th><th>Role</th></tr>");

                String custQuery = "SELECT Customer_Identifier, Name, Email, Status, Manager FROM Customer ORDER BY Customer_Identifier";
                try (PreparedStatement pstmt = conn.prepareStatement(custQuery)) {
                    ResultSet rs = pstmt.executeQuery();
                    while (rs.next()) {
                        String status = rs.getString("Status");
                        String color = status.equals("Gold") ? "#ffd700" : status.equals("Silver") ? "#c0c0c0" : status.equals("Green") ? "#90ee90" : "#ffffff";
                        html.append("<tr>")
                            .append("<td><strong>").append(rs.getString("Customer_Identifier")).append("</strong></td>")
                            .append("<td>").append(rs.getString("Name")).append("</td>")
                            .append("<td>").append(rs.getString("Email")).append("</td>")
                            .append("<td style='background-color: ").append(color).append(";'>").append(status).append("</td>")
                            .append("<td>").append(rs.getInt("Manager") == 1 ? "<strong style='color:#fd7e14;'>Manager</strong>" : "Customer").append("</td>")
                            .append("</tr>");
                    }
                }
                html.append("</table>");

                html.append("<h3>Live Catalog Inventory</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white;'>");
                html.append("<tr style='background-color: #e9ecef;'><th>Stock #</th><th>Category</th><th>Manufacturer</th><th>Model</th><th>Attributes</th><th>Compatible Subs</th><th>Warranty</th><th>Current Price</th></tr>");

                String catQuery = "SELECT c.Stock_Number, c.Category, c.Manufacturer, c.Model_Number, c.Warranty, c.Price, " +
                                  "(SELECT LISTAGG(Attribute_Name || ': ' || Attribute_Value, '<br>') WITHIN GROUP (ORDER BY Attribute_Name) FROM Product_Attribute WHERE Stock_Number = c.Stock_Number) AS Attributes, " +
                                  "(SELECT LISTAGG(Substitute_Stock_Number, ', ') WITHIN GROUP (ORDER BY Substitute_Stock_Number) FROM Compatibility WHERE Replaced_Stock_Number = c.Stock_Number) AS Substitutes " +
                                  "FROM Catalog c ORDER BY c.Stock_Number";
                
                try (PreparedStatement pstmt = conn.prepareStatement(catQuery)) {
                    ResultSet rs = pstmt.executeQuery();
                    while (rs.next()) {
                        String attributes = rs.getString("Attributes");
                        String substitutes = rs.getString("Substitutes");
                        
                        html.append("<tr>")
                            .append("<td><strong>").append(rs.getString("Stock_Number")).append("</strong></td>")
                            .append("<td>").append(rs.getString("Category")).append("</td>")
                            .append("<td>").append(rs.getString("Manufacturer")).append("</td>")
                            .append("<td>").append(rs.getString("Model_Number")).append("</td>")
                            .append("<td style='font-size: 13px;'>").append(attributes != null ? attributes : "<span style='color: #999;'>None</span>").append("</td>")
                            .append("<td style='font-size: 13px; color: #dc3545;'>").append(substitutes != null ? substitutes : "<span style='color: #999;'>None</span>").append("</td>")
                            .append("<td>").append(rs.getInt("Warranty")).append(" mo</td>")
                            .append("<td><strong>$").append(String.format("%.2f", rs.getDouble("Price"))).append("</strong></td>")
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

        // Detailed monthly report: sales per product, per category, and the top customer.
        app.get("/manager/report", ctx -> {
            String month = ctx.queryParam("month");
            String customerId = ctx.queryParam("customer_id");
            if (customerId == null) customerId = "";

            StringBuilder html = new StringBuilder();
            html.append("<html><body style='font-family: Arial; max-width: 900px; margin: 40px auto; padding: 20px; border: 1px solid #333; border-radius: 10px; background-color: #f8f9fa;'>");
            html.append("<h2>Monthly Sales Report</h2>");
            html.append("<a href='/manager?customer_id=").append(customerId).append("' style='text-decoration:none;color:#007bff;'>&larr; Back to Manager Panel</a><hr>");

            try (Connection conn = getConnection()) {

                // Build the month selector from months that actually have orders.
                List<String> months = new ArrayList<>();
                try (PreparedStatement pstmt = conn.prepareStatement(
                        "SELECT DISTINCT TO_CHAR(Order_Timestamp, 'YYYY-MM') AS M FROM Customer_Order ORDER BY M DESC")) {
                    ResultSet rs = pstmt.executeQuery();
                    while (rs.next()) months.add(rs.getString("M"));
                }

                if (months.isEmpty()) {
                    html.append("<p>No sales data available yet.</p></body></html>");
                    ctx.html(html.toString());
                    return;
                }

                // Default to the most recent month with data.
                if (month == null || month.trim().isEmpty() || !months.contains(month)) {
                    month = months.get(0);
                }

                html.append("<form action='/manager/report' method='get' style='margin-bottom:20px;'>");
                html.append("<label style='font-weight:bold;margin-right:10px;'>Report Month:</label>");
                html.append("<select name='month' onchange='this.form.submit()' style='padding:6px;'>");
                for (String m : months) {
                    html.append("<option value='").append(m).append("'").append(m.equals(month) ? " selected" : "").append(">").append(m).append("</option>");
                }
                html.append("</select>");
                html.append("<noscript><button type='submit' style='margin-left:10px;padding:6px 12px;'>Go</button></noscript>");
                html.append("</form>");

                html.append("<h3>Report for ").append(month).append("</h3>");

                // ── Overall totals (goods + shipping) ──
                double goods = 0, shipping = 0;
                int orders = 0;
                try (PreparedStatement pstmt = conn.prepareStatement(
                        "SELECT COUNT(DISTINCT o.Order_Number) AS Orders, NVL(SUM(c.Sold_Price * c.Quantity), 0) AS Goods " +
                        "FROM Customer_Order o JOIN Contains c ON o.Order_Number = c.Order_Number " +
                        "WHERE TO_CHAR(o.Order_Timestamp, 'YYYY-MM') = ?")) {
                    pstmt.setString(1, month);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) { orders = rs.getInt("Orders"); goods = rs.getDouble("Goods"); }
                }
                try (PreparedStatement pstmt = conn.prepareStatement(
                        "SELECT NVL(SUM(Shipping_Fee), 0) AS Shipping FROM Customer_Order WHERE TO_CHAR(Order_Timestamp, 'YYYY-MM') = ?")) {
                    pstmt.setString(1, month);
                    ResultSet rs = pstmt.executeQuery();
                    if (rs.next()) shipping = rs.getDouble("Shipping");
                }
                html.append("<p style='background:white;padding:10px;border:1px solid #ccc;border-radius:6px;'>")
                    .append("<strong>Orders:</strong> ").append(orders)
                    .append(" &nbsp;|&nbsp; <strong>Goods Sales:</strong> $").append(String.format("%.2f", goods))
                    .append(" &nbsp;|&nbsp; <strong>Shipping &amp; Handling:</strong> $").append(String.format("%.2f", shipping))
                    .append(" &nbsp;|&nbsp; <strong>Total Revenue:</strong> $").append(String.format("%.2f", goods + shipping))
                    .append("</p>");

                // ── Sales per product ──
                html.append("<h3>Sales per Product</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color:#d1ecf1;'><th>Stock #</th><th>Product</th><th>Category</th><th>Qty Sold</th><th>Amount</th></tr>");
                String prodQuery =
                    "SELECT c.Stock_Number, cat.Manufacturer, cat.Model_Number, cat.Category, " +
                    "SUM(c.Quantity) AS Qty, SUM(c.Sold_Price * c.Quantity) AS Amount " +
                    "FROM Customer_Order o JOIN Contains c ON o.Order_Number = c.Order_Number " +
                    "JOIN Catalog cat ON c.Stock_Number = cat.Stock_Number " +
                    "WHERE TO_CHAR(o.Order_Timestamp, 'YYYY-MM') = ? " +
                    "GROUP BY c.Stock_Number, cat.Manufacturer, cat.Model_Number, cat.Category " +
                    "ORDER BY Amount DESC";
                try (PreparedStatement pstmt = conn.prepareStatement(prodQuery)) {
                    pstmt.setString(1, month);
                    ResultSet rs = pstmt.executeQuery();
                    boolean has = false;
                    while (rs.next()) {
                        has = true;
                        html.append("<tr>")
                            .append("<td><strong>").append(rs.getString("Stock_Number")).append("</strong></td>")
                            .append("<td>").append(rs.getString("Manufacturer")).append(" ").append(rs.getString("Model_Number")).append("</td>")
                            .append("<td>").append(rs.getString("Category")).append("</td>")
                            .append("<td>").append(rs.getInt("Qty")).append("</td>")
                            .append("<td><strong>$").append(String.format("%.2f", rs.getDouble("Amount"))).append("</strong></td>")
                            .append("</tr>");
                    }
                    if (!has) html.append("<tr><td colspan='5' style='text-align:center;'>No product sales this month.</td></tr>");
                }
                html.append("</table>");

                // ── Sales per category ──
                html.append("<h3>Sales per Category</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white; margin-bottom: 30px;'>");
                html.append("<tr style='background-color:#d1ecf1;'><th>Category</th><th>Qty Sold</th><th>Amount</th></tr>");
                String catQuery =
                    "SELECT cat.Category, SUM(c.Quantity) AS Qty, SUM(c.Sold_Price * c.Quantity) AS Amount " +
                    "FROM Customer_Order o JOIN Contains c ON o.Order_Number = c.Order_Number " +
                    "JOIN Catalog cat ON c.Stock_Number = cat.Stock_Number " +
                    "WHERE TO_CHAR(o.Order_Timestamp, 'YYYY-MM') = ? " +
                    "GROUP BY cat.Category ORDER BY Amount DESC";
                try (PreparedStatement pstmt = conn.prepareStatement(catQuery)) {
                    pstmt.setString(1, month);
                    ResultSet rs = pstmt.executeQuery();
                    boolean has = false;
                    while (rs.next()) {
                        has = true;
                        html.append("<tr>")
                            .append("<td><strong>").append(rs.getString("Category")).append("</strong></td>")
                            .append("<td>").append(rs.getInt("Qty")).append("</td>")
                            .append("<td><strong>$").append(String.format("%.2f", rs.getDouble("Amount"))).append("</strong></td>")
                            .append("</tr>");
                    }
                    if (!has) html.append("<tr><td colspan='3' style='text-align:center;'>No category sales this month.</td></tr>");
                }
                html.append("</table>");

                // ── Top customer (and full ranking) ──
                html.append("<h3>Customer Purchases (Top Buyer Highlighted)</h3>");
                html.append("<table border='1' cellpadding='8' style='border-collapse: collapse; width: 100%; background: white;'>");
                html.append("<tr style='background-color:#d1ecf1;'><th>Rank</th><th>Customer</th><th>Total Purchased</th></tr>");
                String custQuery =
                    "SELECT o.Customer_Identifier, cu.Name, SUM(c.Sold_Price * c.Quantity) AS Total " +
                    "FROM Customer_Order o JOIN Contains c ON o.Order_Number = c.Order_Number " +
                    "JOIN Customer cu ON o.Customer_Identifier = cu.Customer_Identifier " +
                    "WHERE TO_CHAR(o.Order_Timestamp, 'YYYY-MM') = ? " +
                    "GROUP BY o.Customer_Identifier, cu.Name ORDER BY Total DESC";
                try (PreparedStatement pstmt = conn.prepareStatement(custQuery)) {
                    pstmt.setString(1, month);
                    ResultSet rs = pstmt.executeQuery();
                    int rank = 0;
                    while (rs.next()) {
                        rank++;
                        String rowStyle = "text-align: center;";
                        rowStyle += (rank == 1) ? "background-color:#fff3cd;" : "";
                        html.append("<tr style='").append(rowStyle).append("'>")
                            .append("<td>").append(String.valueOf(rank)).append("</td>")
                            .append("<td>").append(rs.getString("Name")).append(" (").append(rs.getString("Customer_Identifier")).append(")</td>")
                            .append("<td><strong>$").append(String.format("%.2f", rs.getDouble("Total"))).append("</strong></td>")
                            .append("</tr>");
                    }
                    if (rank == 0) html.append("<tr><td colspan='3' style='text-align:center;'>No customer purchases this month.</td></tr>");
                }
                html.append("</table>");

            } catch (Exception e) {
                html.append("<p style='color:red;'>Database Error: ").append(e.getMessage()).append("</p>");
            }

            html.append("</body></html>");
            ctx.html(html.toString());
        });

        // Merchandise a catalog listing: set Category and/or Warranty for a stock number.
        // Used to complete the stub eDEPOT auto-creates when it receives a new product.
        app.post("/manager/update-catalog", ctx -> {
            String stockNumber = ctx.formParam("stock_number");
            String priceStr = ctx.formParam("price");
            String category = ctx.formParam("category");
            String warrantyStr = ctx.formParam("warranty");
            List<String> attrNames = ctx.formParams("attr_name");
            List<String> attrVals = ctx.formParams("attr_val");
            List<String> compStocks = ctx.formParams("comp_stock");
            List<String> delAttrNames = ctx.formParams("del_attr_name");
            List<String> delCompStocks = ctx.formParams("del_comp_stock");
            String managerId = ctx.formParam("manager_id");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            Connection conn = null;
            try {
                conn = getConnection();
                conn.setAutoCommit(false);

                List<String> sets = new ArrayList<>();
                List<Object> vals = new ArrayList<>();
                if (priceStr != null && !priceStr.trim().isEmpty()) { sets.add("Price = ?"); vals.add(Double.parseDouble(priceStr.trim())); }
                if (category != null && !category.trim().isEmpty()) { sets.add("Category = ?"); vals.add(category.trim()); }
                if (warrantyStr != null && !warrantyStr.trim().isEmpty()) { sets.add("Warranty = ?"); vals.add(Integer.parseInt(warrantyStr.trim())); }

                if (!sets.isEmpty()) {
                    String sql = "UPDATE Catalog SET " + String.join(", ", sets) + " WHERE Stock_Number = ?";
                    try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                        int idx = 1;
                        for (Object v : vals) pstmt.setObject(idx++, v);
                        pstmt.setString(idx, stockNumber == null ? "" : stockNumber.trim());
                        int rowsAffected = pstmt.executeUpdate();
                        if (rowsAffected == 0) {
                            conn.rollback();
                            ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'><h2 style='color:red;'>Error: Stock Number not found.</h2><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
                            return;
                        }
                    }
                }

                if (attrNames != null && attrVals != null) {
                    for (int i = 0; i < attrNames.size(); i++) {
                        String aName = attrNames.get(i) != null ? attrNames.get(i).trim() : "";
                        String aVal = (i < attrVals.size() && attrVals.get(i) != null) ? attrVals.get(i).trim() : "";
                        if (!aName.isEmpty() && !aVal.isEmpty()) {
                            String mergeAttr = "MERGE INTO Product_Attribute t " +
                                               "USING (SELECT ? AS sn, ? AS an, ? AS av FROM dual) s " +
                                               "ON (t.Stock_Number = s.sn AND t.Attribute_Name = s.an) " +
                                               "WHEN MATCHED THEN UPDATE SET t.Attribute_Value = s.av " +
                                               "WHEN NOT MATCHED THEN INSERT (Stock_Number, Attribute_Name, Attribute_Value) VALUES (s.sn, s.an, s.av)";
                            try (PreparedStatement psMerge = conn.prepareStatement(mergeAttr)) {
                                psMerge.setString(1, stockNumber == null ? "" : stockNumber.trim());
                                psMerge.setString(2, aName);
                                psMerge.setString(3, aVal);
                                psMerge.executeUpdate();
                            }
                        }
                    }
                }

                if (compStocks != null) {
                    for (String comp : compStocks) {
                        if (comp != null && !comp.trim().isEmpty()) {
                            String mergeComp = "MERGE INTO Compatibility t " +
                                               "USING (SELECT ? AS rsn, ? AS ssn FROM dual) s " +
                                               "ON (t.Replaced_Stock_Number = s.rsn AND t.Substitute_Stock_Number = s.ssn) " +
                                               "WHEN NOT MATCHED THEN INSERT (Replaced_Stock_Number, Substitute_Stock_Number) VALUES (s.rsn, s.ssn)";
                            try (PreparedStatement psMergeComp = conn.prepareStatement(mergeComp)) {
                                psMergeComp.setString(1, stockNumber == null ? "" : stockNumber.trim());
                                psMergeComp.setString(2, comp.trim());
                                psMergeComp.executeUpdate();
                            }
                        }
                    }
                }

                if (delAttrNames != null) {
                    for (String dName : delAttrNames) {
                        if (dName != null && !dName.trim().isEmpty()) {
                            String delSql = "DELETE FROM Product_Attribute WHERE Stock_Number = ? AND Attribute_Name = ?";
                            try (PreparedStatement psDel = conn.prepareStatement(delSql)) {
                                psDel.setString(1, stockNumber == null ? "" : stockNumber.trim());
                                psDel.setString(2, dName.trim());
                                psDel.executeUpdate();
                            }
                        }
                    }
                }

                if (delCompStocks != null) {
                    for (String dComp : delCompStocks) {
                        if (dComp != null && !dComp.trim().isEmpty()) {
                            String delSql = "DELETE FROM Compatibility WHERE Replaced_Stock_Number = ? AND Substitute_Stock_Number = ?";
                            try (PreparedStatement psDel = conn.prepareStatement(delSql)) {
                                String sn = stockNumber == null ? "" : stockNumber.trim();
                                String cs = dComp.trim();
                                psDel.setString(1, sn);
                                psDel.setString(2, cs);
                                psDel.executeUpdate();
                            }
                        }
                    }
                }

                conn.commit();
                ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'><h2>Catalog Listing Updated!</h2><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
            } catch (Exception e) {
                if (conn != null) try { conn.rollback(); } catch (Exception ignore) {}
                ctx.html("<html><body><h2>Database Error</h2><p>" + e.getMessage() + "</p></body></html>");
            } finally {
                if (conn != null) try { conn.close(); } catch (Exception ignore) {}
            }
        });

        app.post("/manager/update-status", ctx -> {
            String customerId = ctx.formParam("customer_id");
            String newStatus = ctx.formParam("new_status");
            String managerId = ctx.formParam("manager_id");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            try (Connection conn = getConnection()) {
                String updateQuery = "UPDATE Customer SET Status = ? WHERE Customer_Identifier = ?";
                
                try (PreparedStatement pstmt = conn.prepareStatement(updateQuery)) {
                    pstmt.setString(1, newStatus);
                    pstmt.setString(2, customerId);
                    int rowsAffected = pstmt.executeUpdate();
                    
                    if (rowsAffected > 0) {
                        ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'><h2>Customer Status Updated to " + newStatus + "!</h2><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
                    } else {
                        ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'><h2 style='color:red;'>Error: Customer ID not found.</h2><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
                    }
                }
            } catch (Exception e) {
                ctx.html("<html><body><h2>Database Error</h2><p>" + e.getMessage() + "</p></body></html>");
            }
        });

        // Automate status adjustment: recompute every customer's tier from their sales.
        app.post("/manager/auto-status", ctx -> {
            String managerId = ctx.formParam("manager_id");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            try (Connection conn = getConnection()) {
                List<String> ids = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement("SELECT Customer_Identifier FROM Customer")) {
                    ResultSet rs = ps.executeQuery();
                    while (rs.next()) ids.add(rs.getString(1));
                }
                for (String id : ids) recomputeStatus(conn, id);

                ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'>" +
                         "<h2>Customer Statuses Auto-Updated</h2>" +
                         "<p>Recomputed tier for " + ids.size() + " customer(s) from their last three purchases.</p>" +
                         "<a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
            } catch (Exception e) {
                ctx.html("<html><body><h2>Database Error</h2><p>" + e.getMessage() + "</p></body></html>");
            }
        });

        // Send an order to a manufacturer: render a printable purchase order (shipment → eDEPOT).
        app.post("/manager/manufacturer-order", ctx -> {
            String companyName = ctx.formParam("company_name");
            String manufacturer = ctx.formParam("manufacturer");
            List<String> models = ctx.formParams("model_number");
            List<String> qtys = ctx.formParams("quantity");
            String managerId = ctx.formParam("manager_id");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            // 1. Build the form-encoded payload for eDEPOT. eDEPOT mints the unified SN- notice ID
            //    and returns it in the X-Notice-Id response header, so we don't generate one here.
            StringBuilder formBody = new StringBuilder();
            formBody.append("company_name=").append(java.net.URLEncoder.encode(companyName != null ? companyName : "eMART", "UTF-8"));
            
            boolean hasValidItems = false;
            for (int i = 0; i < models.size(); i++) {
                String model = models.get(i) != null ? models.get(i).trim() : "";
                String qtyStr = (i < qtys.size() && qtys.get(i) != null) ? qtys.get(i).trim() : "";
                
                if (!model.isEmpty() && !qtyStr.isEmpty() && Integer.parseInt(qtyStr) > 0) {
                    formBody.append("&manufacturer=").append(java.net.URLEncoder.encode(manufacturer, "UTF-8"));
                    formBody.append("&model_number=").append(java.net.URLEncoder.encode(model, "UTF-8"));
                    formBody.append("&quantity=").append(java.net.URLEncoder.encode(qtyStr, "UTF-8"));
                    hasValidItems = true;
                }
            }

            if (!hasValidItems) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Error: No valid items to order.</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                return;
            }

            // 3. Send the HTTP POST to eDEPOT
            try {
                java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:7071/external/shipping-notice"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(formBody.toString()))
                        .build();
                        
                java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
                        .send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
                        
                if (response.statusCode() == 200) {
                    String snId = response.headers().firstValue("X-Notice-Id").orElse("(assigned by eDEPOT)");
                    ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:#28a745;'>Purchase Order Sent!</h2><p>Notice " + snId + " was successfully transmitted to the eDEPOT warehouse.</p><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
                } else {
                    throw new Exception("eDEPOT rejected the order. Status: " + response.statusCode());
                }
            } catch (Exception e) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Failed to contact warehouse</h2><p>" + e.getMessage() + "</p><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
            }
        });

        // Delete sales transactions no longer needed for status: keep each customer's 3 most
        // recent orders, permanently remove the rest (Contains rows cascade-delete).
        app.post("/manager/purge-transactions", ctx -> {
            String managerId = ctx.formParam("manager_id");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            try (Connection conn = getConnection()) {
                String del =
                    "DELETE FROM Customer_Order WHERE Order_Number IN (" +
                    "  SELECT Order_Number FROM (" +
                    "    SELECT Order_Number, ROW_NUMBER() OVER (PARTITION BY Customer_Identifier ORDER BY Order_Timestamp DESC) AS rn " +
                    "    FROM Customer_Order" +
                    "  ) WHERE rn > 3)";
                try (PreparedStatement ps = conn.prepareStatement(del)) {
                    int deleted = ps.executeUpdate();
                    ctx.html("<html><body style='font-family:Arial; text-align:center; margin-top:50px;'>" +
                             "<h2>Old Transactions Purged</h2>" +
                             "<p>Deleted " + deleted + " order(s) no longer needed for computing customer status.</p>" +
                             "<a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
                }
            } catch (Exception e) {
                ctx.html("<html><body><h2>Database Error</h2><p>" + e.getMessage() + "</p></body></html>");
            }
        });

        // Edit the store policy (discounts, shipping & handling, free-ship threshold). The rules
        // live in the DB (§2.3) so they can change at any time; checkout reads them on each order.
        // Blank fields keep their current value; percentages are validated to the 0–100 range.
        app.post("/manager/update-policy", ctx -> {
            String managerId = ctx.formParam("manager_id");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            // Column ⇒ submitted value. Free_Shipping_Threshold is a dollar amount (no upper cap);
            // every other field is a percentage constrained to 0–100.
            String[][] fields = {
                {"Gold_Discount",   ctx.formParam("gold_discount")},
                {"Silver_Discount", ctx.formParam("silver_discount")},
                {"Green_Discount",  ctx.formParam("green_discount")},
                {"New_Discount",    ctx.formParam("new_discount")},
                {"Gold_Shipping",   ctx.formParam("gold_shipping")},
                {"Silver_Shipping", ctx.formParam("silver_shipping")},
                {"Green_Shipping",  ctx.formParam("green_shipping")},
                {"New_Shipping",    ctx.formParam("new_shipping")},
                {"Free_Shipping_Threshold", ctx.formParam("free_shipping_threshold")}
            };

            List<String> sets = new ArrayList<>();
            List<Double> vals = new ArrayList<>();
            try {
                for (String[] f : fields) {
                    if (f[1] == null || f[1].trim().isEmpty()) continue;   // blank ⇒ keep current value
                    double v = Double.parseDouble(f[1].trim());
                    boolean isThreshold = f[0].equals("Free_Shipping_Threshold");
                    if (v < 0 || (!isThreshold && v > 100)) {
                        throw new IllegalArgumentException(f[0].replace('_', ' ') +
                                (isThreshold ? " cannot be negative." : " must be between 0 and 100."));
                    }
                    sets.add(f[0] + " = ?");
                    vals.add(v);
                }
            } catch (NumberFormatException nfe) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Invalid number in store policy.</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                return;
            } catch (IllegalArgumentException ve) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>" + ve.getMessage() + "</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                return;
            }

            if (sets.isEmpty()) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>No values provided to update.</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                return;
            }

            try (Connection conn = getConnection()) {
                String sql = "UPDATE Store_Policy SET " + String.join(", ", sets) + " WHERE Policy_ID = 1";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    int i = 1;
                    for (Double v : vals) ps.setDouble(i++, v);
                    ps.executeUpdate();
                }
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:#28a745;'>Store Policy Updated!</h2><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
            } catch (Exception e) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Update Failed</h2><p>" + e.getMessage() + "</p><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
            }
        });

        // Grant or revoke a customer's manager privilege (Customer.Manager = 1/0). A manager
        // cannot revoke their own access, to avoid locking themselves out of the dashboard.
        app.post("/manager/update-manager-access", ctx -> {
            String managerId = ctx.formParam("manager_id");
            String targetId = ctx.formParam("customer_id");
            String isManagerStr = ctx.formParam("is_manager");
            String retUrl = "/manager" + (managerId != null ? "?customer_id=" + managerId : "");

            if (targetId == null || targetId.trim().isEmpty()) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Customer ID is required.</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                return;
            }
            targetId = targetId.trim();
            int isManager = "1".equals(isManagerStr) ? 1 : 0;

            // Guard: don't let a manager demote themselves out of the dashboard mid-session.
            if (isManager == 0 && targetId.equalsIgnoreCase(managerId == null ? "" : managerId.trim())) {
                ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>You cannot revoke your own manager access.</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                return;
            }

            try (Connection conn = getConnection()) {
                String sql = "UPDATE Customer SET Manager = ? WHERE Customer_Identifier = ?";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, isManager);
                    ps.setString(2, targetId);
                    if (ps.executeUpdate() > 0) {
                        String verb = (isManager == 1) ? "granted" : "revoked";
                        ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:#28a745;'>Manager access " + verb + " for " + targetId + ".</h2><a href='" + retUrl + "'>Return to Dashboard</a></body></html>");
                    } else {
                        ctx.html("<html><body style='font-family:Arial;text-align:center;margin-top:50px;'><h2 style='color:red;'>Error: Customer ID not found.</h2><a href='" + retUrl + "'>Back to Dashboard</a></body></html>");
                    }
                }
            } catch (Exception e) {
                ctx.html("<html><body><h2>Database Error</h2><p>" + e.getMessage() + "</p></body></html>");
            }
        });
    }

    // Recomputes a customer's status from the total of their last three purchases (§2.2) and
    // writes it back. Purchase amount per order = discounted goods (Sold_Price × Qty) + shipping fee.
    private static String recomputeStatus(Connection conn, String customerId) throws Exception {
        double total = 0;
        int n = 0;
        String sql =
            "SELECT NVL(SUM(t.total), 0) AS s, COUNT(*) AS n FROM (" +
            "  SELECT (SELECT NVL(SUM(c.Sold_Price * c.Quantity), 0) FROM Contains c WHERE c.Order_Number = o.Order_Number) + o.Shipping_Fee AS total " +
            "  FROM Customer_Order o WHERE o.Customer_Identifier = ? " +
            "  ORDER BY o.Order_Timestamp DESC FETCH FIRST 3 ROWS ONLY" +
            ") t";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, customerId);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) { total = rs.getDouble("s"); n = rs.getInt("n"); }
        }

        String status;
        if (n == 0) status = "New";              // no completed purchases
        else if (total > 500) status = "Gold";
        else if (total > 100) status = "Silver";
        else status = "Green";                   // any completed purchase in the (0, 100] band

        try (PreparedStatement ps = conn.prepareStatement("UPDATE Customer SET Status = ? WHERE Customer_Identifier = ?")) {
            ps.setString(1, status);
            ps.setString(2, customerId);
            ps.executeUpdate();
        }
        return status;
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