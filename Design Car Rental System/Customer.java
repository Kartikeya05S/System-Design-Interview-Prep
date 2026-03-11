class Customer {

    private final String id;
    private final String name;
    private final String email;
    private final String drivingLicense;

    Customer(String id, String name, String email, String drivingLicense) {
        this.id = id;
        this.name = name;
        this.email = email;
        this.drivingLicense = drivingLicense;
    }

    String getId() { return id; }
    String getName() { return name; }
    String getEmail() { return email; }
    String getDrivingLicense() { return drivingLicense; }
}
