# CoopFinNetwork SDK for Java

Java 11+, depends only on Gson. Works from Kotlin and Android too.

**Gradle (JitPack)**
```
repositories { maven { url 'https://jitpack.io' } }
dependencies { implementation 'com.github.CoopfinNetwork:coopfinnetwork-sdk-java:v0.2.0' }
```

```java
CoopFinNetwork cfn = CoopFinNetwork.builder(System.getenv("CFN_API_KEY"), System.getenv("CFN_SECRET_KEY"))
    .environment("sandbox") // default; "live" for real payments
    .build();

JsonObject s = cfn.checkout().createSession(Map.of(
    "order_id", "order-1043", "amount", "25.00", "description", "Order #1043",
    "success_url", "https://shop.example.com/paid", "error_url", "https://shop.example.com/failed"));
System.out.println(s.get("checkout_url").getAsString());
boolean paid = cfn.checkout().getSession("order-1043").get("paid").getAsBoolean();
```

Services: `checkout()`, `cardholders()`, `cards()` (brand `"visa"` or `"mastercard"` first), `esim()` (`plans`, `order`, `status`, `qr`),
`airtime()` (`operators`, `send`, `status`), `wallet()`, plus `request()` for any endpoint. Parameters keep the API's own names.
Orders and top-ups take a `reference`: replaying it never charges twice. Failures throw `CoopFinNetworkException`
(`getStatus()`, `getMessage()`, `getBody()`); refused keys throw `AuthenticationException`.
Docs: https://docs.coopfinnetwork.com. Tests: `mvn test`.

## Card payments

Visa and Mastercard from your customers: they go straight to the card page. Live needs the Card payments service
and a payout account; in the sandbox you simulate success or failure. Minimum 5 USD.

```java
JsonObject p = cfn.cardPayments().create(Map.of("reference_id", "order-1044", "amount", "25.00", "description", "Order #1044",
    "success_url", "https://shop.example.com/paid", "error_url", "https://shop.example.com/failed"));
// send the customer to payment_url, then:
JsonObject s = cfn.cardPayments().get("order-1044");
cfn.checkout().cancelSubscription("plan-7", true);
```

