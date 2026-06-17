# eMart
A simple shopping website with a warehouse component. Good database design, horrible for security.


This project was for my Database class. Its a simple Java based website that uses oracle cloud database. It's desgined with at lease 1 Normal Form...


It's actually 2 websites. A shopping website on port 7070 and a warehouse website on 7071. They both have their own databases and communicate to each other using a RESTful interface.

From a security perspective it's atrocious, even from a purely entry level perspective.
There are some prepared SQL statements but I did not ensure any sanitization. 
Also Insecure Direct Object References in each REST query. The logged in user is a plaintext parameter, no user session cookie. This was a design choice given the project presentation.
The passwords in the database are also stored in plaintext, no hashing or salting.

I'd love to analyze this program until it's a completley hardened system. Add it to the list of fun automation experiments.
