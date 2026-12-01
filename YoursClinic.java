import java.util.*;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.security.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Yours Clinic - Milestone 2 working console application.
 * Demo data is stored in memory and resets when the application is restarted.
 */
public class YoursClinic {
    private static final Scanner SC = new Scanner(System.in);
    private static final int MAX_ATTEMPTS = 3;
    private static final long LOCK_MS = 15 * 60 * 1000L;
    private static final int PBKDF2_ITERATIONS = 120_000;
    private static final int HASH_BITS = 256;
    private static final Map<String, User> users = new HashMap<>();
    private static final List<Patient> patients = new ArrayList<>();
    private static final List<Appointment> appointments = new ArrayList<>();
    private static int nextPatientId = 1001;
    private static int nextAppointmentId = 2001;

    enum Role { ADMIN, RECEPTIONIST, DOCTOR }

    static class User {
        String username, displayName;
        Role role;
        byte[] salt, passwordHash;
        int failedAttempts;
        long lockedUntil;
        User(String username, String displayName, Role role, String password) {
            this.username = username; this.displayName = displayName; this.role = role;
            this.salt = ranmariamdomSalt(); this.passwordHash = hashPassword(password.toCharArray(), salt);
        }
    }
    static class Patient {
        int id; String name, phone, birthDate, assignedDoctor;
        List<String> notes = new ArrayList<>();
        Patient(int id, String name, String phone, String birthDate, String assignedDoctor) {
            this.id=id; this.name=name; this.phone=phone; this.birthDate=birthDate; this.assignedDoctor=assignedDoctor;
        }
    }
    static class Appointment {
        int id, patientId; String service, date, time, doctorUsername; boolean cancelled;
        Appointment(int id, int patientId, String service, String date, String time, String doctorUsername) {
            this.id=id; this.patientId=patientId; this.service=service; this.date=date; this.time=time; this.doctorUsername=doctorUsername;
        }
    }

    public static void main(String[] args) {
        seedDemoAccounts();
        System.out.println("====================================");
        System.out.println("       YOURS CLINIC MANAGEMENT       ");
        System.out.println("====================================");
        User current = login();
        if (current == null) { System.out.println("Login session ended."); return; }
        mainMenu(current);
        System.out.println("You have safely logged out.");
    }

    private static void seedDemoAccounts() {
        users.put("admin", new User("admin", "Clinic Manager", Role.ADMIN, "Admin123!"));
        users.put("reception", new User("reception", "Receptionist", Role.RECEPTIONIST, "Recep123!"));
        users.put("doctor", new User("doctor", "Clinic Doctor", Role.DOCTOR, "Doctor123!"));
        // Demo patients and appointment for testing; these are fictional records.
        patients.add(new Patient(1001, "Demo Patient", "01012345678", "2000-01-01", "doctor"));
        nextPatientId = 1002;
    }

    private static User login() {
        while (true) {
            System.out.println("\nLogin (type 'exit' to quit)");
            String username = readLine("Username: ");
            if (username.equalsIgnoreCase("exit")) return null;
            User user = users.get(username);
            if (user == null) { System.out.println("Invalid username or password."); continue; }
            long now = System.currentTimeMillis();
            if (user.lockedUntil > now) {
                long mins = Math.max(1, (user.lockedUntil - now + 59999) / 60000);
                System.out.println("Account temporarily locked. Try again in approximately " + mins + " minute(s).");
                continue;
            }
            if (user.lockedUntil != 0 && user.lockedUntil <= now) { user.lockedUntil = 0; user.failedAttempts = 0; }
            String password = readLine("Password: ");
            if (verifyPassword(password, user)) {
                user.failedAttempts = 0; user.lockedUntil = 0;
                System.out.println("Login successful. Welcome, " + user.displayName + "!");
                return user;
            }
            user.failedAttempts++;
            if (user.failedAttempts >= MAX_ATTEMPTS) {
                user.lockedUntil = System.currentTimeMillis() + LOCK_MS;
                System.out.println("Account locked for 15 minutes after repeated failed login attempts.");
            } else {
                System.out.println("Invalid username or password. Attempts remaining: " + (MAX_ATTEMPTS-user.failedAttempts));
            }
        }
    }

    private static void mainMenu(User user) {
        boolean running = true;
        while (running) {
            System.out.println("\n--- Main Menu (" + user.role + ") ---");
            System.out.println("1. Register patient");
            System.out.println("2. Book appointment");
            System.out.println("3. Cancel / reschedule appointment");
            System.out.println("4. Add treatment note");
            System.out.println("5. View patient history");
            if (user.role == Role.ADMIN) System.out.println("6. Clinic summary report");
            System.out.println("0. Logout");
            int choice = readInt("Choose an option: ", 0, user.role == Role.ADMIN ? 6 : 5);
            switch (choice) {
                case 1 -> { if (canRegister(user)) registerPatient(user); else denied(); }
                case 2 -> { if (canManageAppointments(user)) bookAppointment(user); else denied(); }
                case 3 -> { if (canManageAppointments(user)) modifyAppointment(user); else denied(); }
                case 4 -> { if (user.role == Role.DOCTOR) addTreatmentNote(user); else denied(); }
                case 5 -> viewHistory(user);
                case 6 -> { if (user.role == Role.ADMIN) report(); else denied(); }
                case 0 -> running = false;
            }
        }
    }

    private static boolean canRegister(User u) { return u.role == Role.ADMIN || u.role == Role.RECEPTIONIST; }
    private static boolean canManageAppointments(User u) { return u.role == Role.ADMIN || u.role == Role.RECEPTIONIST; }
    private static void denied() { System.out.println("Access denied. Your account is not permitted to perform this action."); }

    private static void registerPatient(User user) {
        System.out.println("\n--- Register Patient ---");
        String name = readNonEmpty("Patient name: ");
        String phone = readPhone("Phone (11 digits): ");
        String birth = readDate("Birth date (YYYY-MM-DD): ");
        String doctor = readNonEmpty("Assigned doctor username (doctor): ");
        if (!users.containsKey(doctor) || users.get(doctor).role != Role.DOCTOR) {
            System.out.println("Invalid doctor selection. Patient was not registered."); return;
        }
        Patient p = new Patient(nextPatientId++, name, phone, birth, doctor);
        patients.add(p);
        System.out.println("Patient registered successfully. Patient ID: " + p.id);
    }

    private static void bookAppointment(User user) {
        System.out.println("\n--- Book Appointment ---");
        int patientId = readInt("Patient ID: ", 1, Integer.MAX_VALUE);
        Patient patient = findPatient(patientId);
        if (patient == null) { System.out.println("Patient not found. No appointment was created."); return; }
        String service = readNonEmpty("Service: ");
        String date = readDate("Appointment date (YYYY-MM-DD): ");
        if (LocalDate.parse(date).isBefore(LocalDate.now())) { System.out.println("Appointment date must not be in the past."); return; }
        String time = readTime("Time (HH:MM): ");
        String doctor = patient.assignedDoctor;
        if (hasConflict(doctor, date, time)) { System.out.println("That doctor already has an appointment at this time. Choose another slot."); return; }
        appointments.add(new Appointment(nextAppointmentId++, patientId, service, date, time, doctor));
        System.out.println("Appointment booked. Appointment ID: " + (nextAppointmentId-1));
    }

    private static void modifyAppointment(User user) {
        System.out.println("\n--- Cancel / Reschedule ---");
        int id = readInt("Appointment ID: ", 1, Integer.MAX_VALUE);
        Appointment a = findAppointment(id);
        if (a == null || a.cancelled) { System.out.println("Appointment not found or already cancelled."); return; }
        System.out.println("1. Cancel\n2. Reschedule\n0. Back");
        int choice = readInt("Choose: ", 0, 2);
        if (choice == 1) { a.cancelled = true; System.out.println("Appointment cancelled."); }
        else if (choice == 2) {
            String date = readDate("New date (YYYY-MM-DD): ");
            if (LocalDate.parse(date).isBefore(LocalDate.now())) { System.out.println("Date must not be in the past."); return; }
            String time = readTime("New time (HH:MM): ");
            if (hasConflict(a.doctorUsername, date, time, a.id)) { System.out.println("Time slot conflict. Appointment unchanged."); return; }
            a.date=date; a.time=time; System.out.println("Appointment rescheduled successfully.");
        }
    }

    private static void addTreatmentNote(User user) {
        System.out.println("\n--- Add Treatment Note ---");
        int id = readInt("Patient ID: ", 1, Integer.MAX_VALUE);
        Patient p = findPatient(id);
        if (p == null) { System.out.println("Patient not found."); return; }
        if (!p.assignedDoctor.equals(user.username)) { denied(); return; }
        String note = readNonEmpty("Treatment note: ");
        p.notes.add(LocalDate.now() + " | " + note);
        System.out.println("Treatment note added.");
    }

    private static void viewHistory(User user) {
        System.out.println("\n--- View Patient History ---");
        int id = readInt("Patient ID: ", 1, Integer.MAX_VALUE);
        Patient p = findPatient(id);
        if (p == null) { System.out.println("Patient not found."); return; }
        if (user.role == Role.DOCTOR && !p.assignedDoctor.equals(user.username)) { denied(); return; }
        System.out.println("Patient ID: " + p.id + " | Name: " + p.name + " | Phone: " + p.phone + " | DOB: " + p.birthDate);
        System.out.println("Assigned doctor: " + p.assignedDoctor);
        System.out.println("Treatment notes:");
        if (p.notes.isEmpty()) System.out.println("No notes recorded.");
        else for (String note : p.notes) System.out.println("- " + note);
        System.out.println("Appointments:");
        boolean any = false;
        for (Appointment a : appointments) if (a.patientId == p.id) {
            any = true; System.out.println("- ID " + a.id + ": " + a.service + " | " + a.date + " " + a.time + (a.cancelled ? " | CANCELLED" : ""));
        }
        if (!any) System.out.println("No appointments recorded.");
    }

    private static void report() {
        long active = appointments.stream().filter(a -> !a.cancelled).count();
        long cancelled = appointments.stream().filter(a -> a.cancelled).count();
        System.out.println("\n--- Clinic Summary ---");
        System.out.println("Registered patients: " + patients.size());
        System.out.println("Active appointments: " + active);
        System.out.println("Cancelled appointments: " + cancelled);
    }

    private static boolean hasConflict(String doctor, String date, String time) { return hasConflict(doctor,date,time,-1); }
    private static boolean hasConflict(String doctor, String date, String time, int ignoredId) {
        for (Appointment a : appointments) if (!a.cancelled && a.id != ignoredId && a.doctorUsername.equals(doctor) && a.date.equals(date) && a.time.equals(time)) return true;
        return false;
    }
    private static Patient findPatient(int id) { for (Patient p : patients) if (p.id == id) return p; return null; }
    private static Appointment findAppointment(int id) { for (Appointment a : appointments) if (a.id == id) return a; return null; }

    // Recursion is used to re-prompt safely if the input is not a valid integer.
    private static int readInt(String prompt, int min, int max) {
        System.out.print(prompt); String input = SC.nextLine().trim();
        try { int value = Integer.parseInt(input); if (value >= min && value <= max) return value; }
        catch (NumberFormatException ignored) { }
        System.out.println("Invalid input. Please enter a valid number in the allowed range.");
        return readInt(prompt, min, max);
    }
    private static String readLine(String prompt) { System.out.print(prompt); return SC.nextLine().trim(); }
    private static String readNonEmpty(String prompt) {
        String s = readLine(prompt); if (!s.isEmpty()) return s;
        System.out.println("This field cannot be empty."); return readNonEmpty(prompt);
    }
    private static String readPhone(String prompt) {
        String s = readLine(prompt); if (s.matches("01[0-2,5][0-9]{8}")) return s;
        System.out.println("Invalid phone number. Enter an Egyptian mobile number (11 digits)."); return readPhone(prompt);
    }
    private static String readDate(String prompt) {
        String s = readLine(prompt); try { LocalDate.parse(s); return s; }
        catch (DateTimeParseException e) { System.out.println("Invalid date. Use YYYY-MM-DD."); return readDate(prompt); }
    }
    private static String readTime(String prompt) {
        String s = readLine(prompt); try { LocalTime.parse(s); return s; }
        catch (DateTimeParseException e) { System.out.println("Invalid time. Use HH:MM (24-hour format)."); return readTime(prompt); }
    }

    private static byte[] randomSalt() { byte[] salt = new byte[16]; new SecureRandom().nextBytes(salt); return salt; }
    private static byte[] hashPassword(char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, PBKDF2_ITERATIONS, HASH_BITS);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        catch (Exception e) { throw new IllegalStateException("Secure password hashing unavailable."); }
        finally { spec.clearPassword(); Arrays.fill(password, '\0'); }
    }
    private static boolean verifyPassword(String password, User user) {
        byte[] candidate = hashPassword(password.toCharArray(), user.salt);
        return MessageDigest.isEqual(candidate, user.passwordHash);
    }
}


