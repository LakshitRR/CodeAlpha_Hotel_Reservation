import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * HotelApp
 * Console-based hotel reservation system with CSV File I/O (no DB).
 *
 * Features
 *  - Room categories (STANDARD, DELUXE, SUITE)
 *  - Search available rooms (by dates, type, min capacity)
 *  - Book / view / pay / cancel reservations
 *  - Persistent storage: rooms.csv, reservations.csv
 *
 * Compile: javac HotelApp.java
 * Run    : java HotelApp
 */
public class HotelApp {

    /* ========================= DOMAIN ========================= */

    enum RoomType { STANDARD, DELUXE, SUITE }

    static final DateTimeFormatter DTF = DateTimeFormatter.ISO_LOCAL_DATE;

    static final class RoomInfo {
        final String id;           // e.g., R101
        final RoomType type;
        final int capacity;
        final double pricePerNight;

        RoomInfo(String id, RoomType type, int capacity, double price) {
            this.id = id;
            this.type = type;
            this.capacity = capacity;
            this.pricePerNight = price;
        }
    }

    static final class Booking {
        final String id;           // short UUID
        final String roomId;
        final String guestName;
        final LocalDate checkIn;   // inclusive
        final LocalDate checkOut;  // exclusive
        final double totalAmount;
        boolean paid;

        Booking(String id, String roomId, String guestName,
                LocalDate checkIn, LocalDate checkOut,
                double totalAmount, boolean paid) {
            this.id = id;
            this.roomId = roomId;
            this.guestName = guestName;
            this.checkIn = checkIn;
            this.checkOut = checkOut;
            this.totalAmount = totalAmount;
            this.paid = paid;
        }

        long nights() {
            return Duration.between(checkIn.atStartOfDay(), checkOut.atStartOfDay()).toDays();
        }
    }

    /* ========================= STORAGE (CSV) ========================= */

    static final class FileStore {
        private final Path roomsPath = Path.of("rooms.csv");
        private final Path bookingsPath = Path.of("reservations.csv");

        List<RoomInfo> loadRoomsOrSeed() {
            if (!Files.exists(roomsPath)) return defaultRooms();
            List<RoomInfo> result = new ArrayList<>();
            try (BufferedReader br = Files.newBufferedReader(roomsPath)) {
                String line = br.readLine(); // header
                while ((line = br.readLine()) != null) {
                    String[] a = splitCsv(line);
                    result.add(new RoomInfo(
                            a[0],
                            RoomType.valueOf(a[1]),
                            Integer.parseInt(a[2]),
                            Double.parseDouble(a[3])
                    ));
                }
            } catch (Exception e) {
                System.err.println("Failed to read rooms.csv, loading defaults: " + e.getMessage());
                return defaultRooms();
            }
            return result;
        }

        List<Booking> loadBookings() {
            if (!Files.exists(bookingsPath)) return new ArrayList<>();
            List<Booking> result = new ArrayList<>();
            try (BufferedReader br = Files.newBufferedReader(bookingsPath)) {
                String line = br.readLine(); // header
                while ((line = br.readLine()) != null) {
                    String[] a = splitCsv(line);
                    result.add(new Booking(
                            a[0], a[1], unescape(a[2]),
                            LocalDate.parse(a[3]), LocalDate.parse(a[4]),
                            Double.parseDouble(a[5]),
                            Boolean.parseBoolean(a[6])
                    ));
                }
            } catch (Exception e) {
                System.err.println("Failed to read reservations.csv: " + e.getMessage());
            }
            return result;
        }

        void saveAll(Collection<RoomInfo> rooms, Collection<Booking> bookings) {
            try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(roomsPath))) {
                out.println("id,type,capacity,pricePerNight");
                for (RoomInfo r : rooms) {
                    out.printf("%s,%s,%d,%.2f%n", r.id, r.type, r.capacity, r.pricePerNight);
                }
            } catch (IOException e) {
                System.err.println("Failed to write rooms.csv: " + e.getMessage());
            }
            try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(bookingsPath))) {
                out.println("id,roomId,guestName,checkIn,checkOut,totalAmount,paid");
                for (Booking b : bookings) {
                    out.printf("%s,%s,%s,%s,%s,%.2f,%s%n",
                            b.id, b.roomId, escape(b.guestName),
                            DTF.format(b.checkIn), DTF.format(b.checkOut),
                            b.totalAmount, b.paid);
                }
            } catch (IOException e) {
                System.err.println("Failed to write reservations.csv: " + e.getMessage());
            }
        }

        /* ---- CSV helpers (tiny, safe enough for this assignment) ---- */
        private static String escape(String s) { return s.replace("\\", "\\\\").replace(",", "\\,"); }
        private static String unescape(String s) {
            StringBuilder sb = new StringBuilder();
            boolean esc = false;
            for (char c : s.toCharArray()) {
                if (esc) { sb.append(c); esc = false; }
                else if (c == '\\') esc = true;
                else sb.append(c);
            }
            return sb.toString();
        }
        private static String[] splitCsv(String line) {
            List<String> parts = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean esc = false;
            for (char c : line.toCharArray()) {
                if (esc) { cur.append(c); esc = false; }
                else if (c == '\\') { esc = true; }
                else if (c == ',') { parts.add(cur.toString()); cur.setLength(0); }
                else cur.append(c);
            }
            parts.add(cur.toString());
            return parts.toArray(new String[0]);
        }

        private List<RoomInfo> defaultRooms() {
            return List.of(
                new RoomInfo("R101", RoomType.STANDARD, 2, 79.0),
                new RoomInfo("R102", RoomType.STANDARD, 3, 89.0),
                new RoomInfo("R201", RoomType.DELUXE,   2, 119.0),
                new RoomInfo("R202", RoomType.DELUXE,   4, 139.0),
                new RoomInfo("R301", RoomType.SUITE,    4, 199.0),
                new RoomInfo("R302", RoomType.SUITE,    6, 249.0)
            );
        }
    }

    /* ========================= SERVICE ========================= */

    static final class Ledger {
        final Map<String, RoomInfo> rooms = new LinkedHashMap<>();
        final Map<String, Booking> bookings = new LinkedHashMap<>();

        Ledger(List<RoomInfo> initialRooms, List<Booking> initialBookings) {
            for (RoomInfo r : initialRooms) rooms.put(r.id, r);
            for (Booking b : initialBookings) bookings.put(b.id, b);
        }

        List<RoomInfo> search(LocalDate in, LocalDate out, RoomType typeOrNull, Integer minCapOrNull) {
            return rooms.values().stream()
                    .filter(r -> typeOrNull == null || r.type == typeOrNull)
                    .filter(r -> minCapOrNull == null || r.capacity >= minCapOrNull)
                    .filter(r -> available(r.id, in, out))
                    .sorted(Comparator.comparing((RoomInfo r) -> r.type)
                            .thenComparingDouble(r -> r.pricePerNight))
                    .collect(Collectors.toList());
        }

        boolean available(String roomId, LocalDate from, LocalDate to) {
            for (Booking b : bookings.values()) {
                if (!b.roomId.equals(roomId)) continue;
                if (overlap(from, to, b.checkIn, b.checkOut)) return false;
            }
            return true;
        }

        static boolean overlap(LocalDate aStart, LocalDate aEnd,
                               LocalDate bStart, LocalDate bEnd) {
            // ranges are [start, end)
            return !(aEnd.compareTo(bStart) <= 0 || aStart.compareTo(bEnd) >= 0);
        }

        Booking book(String roomId, String guest, LocalDate in, LocalDate out) {
            RoomInfo r = rooms.get(roomId);
            if (r == null) throw new IllegalArgumentException("Room not found.");
            if (in == null || out == null) throw new IllegalArgumentException("Invalid dates.");
            if (!in.isBefore(out)) throw new IllegalArgumentException("Check-out must be after check-in.");
            if (!available(roomId, in, out)) throw new IllegalStateException("Room not available for those dates.");

            long nights = Duration.between(in.atStartOfDay(), out.atStartOfDay()).toDays();
            double amount = nights * r.pricePerNight;
            String id = UUID.randomUUID().toString().substring(0, 8);
            Booking b = new Booking(id, roomId, guest.trim(), in, out, amount, false);
            bookings.put(id, b);
            return b;
        }

        boolean cancel(String bookingId) {
            return bookings.remove(bookingId) != null;
        }

        Optional<Booking> findBooking(String id) {
            return Optional.ofNullable(bookings.get(id));
        }

        boolean markPaid(String id) {
            Booking b = bookings.get(id);
            if (b == null) return false;
            b.paid = true;
            return true;
        }
    }

    /* ========================= UI (Console) ========================= */

    private static final Scanner IN = new Scanner(System.in);

    public static void main(String[] args) {
        FileStore store = new FileStore();
        Ledger ledger = new Ledger(store.loadRoomsOrSeed(), store.loadBookings());

        boolean running = true;
        while (running) {
            System.out.println("""
                ========== Hotel Reservation ==========
                1) List rooms
                2) Search available rooms
                3) Book a room
                4) View a reservation
                5) Pay for reservation (simulate)
                6) Cancel reservation
                7) List all reservations
                0) Save & Exit
                """);
            int choice = readInt("Choose: ", 0, 7);
            try {
                switch (choice) {
                    case 1 -> listRooms(ledger);
                    case 2 -> searchRooms(ledger);
                    case 3 -> bookRoom(ledger, store);
                    case 4 -> viewReservation(ledger);
                    case 5 -> payReservation(ledger, store);
                    case 6 -> cancelReservation(ledger, store);
                    case 7 -> listReservations(ledger);
                    case 0 -> {
                        store.saveAll(ledger.rooms.values(), ledger.bookings.values());
                        System.out.println("Saved. Goodbye!");
                        running = false;
                    }
                }
            } catch (Exception ex) {
                System.out.println("NULL-> " + ex.getMessage());
            }
            System.out.println();
        }
    }

    /* ---------- Menu handlers ---------- */

    private static void listRooms(Ledger ledger) {
        System.out.println("ID    | Type     | Capacity | Price/Night");
        ledger.rooms.values().forEach(r ->
            System.out.printf("%-5s | %-8s | %-8d | %.2f%n", r.id, r.type, r.capacity, r.pricePerNight)
        );
    }

    private static void searchRooms(Ledger ledger) {
        LocalDate in  = readDate("Check-in (YYYY-MM-DD): ");
        LocalDate out = readDate("Check-out (YYYY-MM-DD): ");
        String typeTxt = readLine("Type [STANDARD/DELUXE/SUITE or blank]: ").trim();
        String capTxt  = readLine("Min capacity (blank to skip): ").trim();

        RoomType rt = typeTxt.isEmpty() ? null : RoomType.valueOf(typeTxt.toUpperCase());
        Integer minCap = capTxt.isEmpty() ? null : Integer.valueOf(capTxt);

        List<RoomInfo> found = ledger.search(in, out, rt, minCap);
        if (found.isEmpty()) {
            System.out.println("No rooms matched your filters.");
            return;
        }
        System.out.println("Available rooms:");
        for (RoomInfo r : found) {
            System.out.printf("%s | %s | cap=%d | %.2f/night%n",
                    r.id, r.type, r.capacity, r.pricePerNight);
        }
    }

    private static void bookRoom(Ledger ledger, FileStore store) {
        String roomId = readLine("Room ID: ");
        String guest  = readLine("Guest name: ");
        LocalDate in  = readDate("Check-in (YYYY-MM-DD): ");
        LocalDate out = readDate("Check-out (YYYY-MM-DD): ");

        Booking b = ledger.book(roomId, guest, in, out);
        store.saveAll(ledger.rooms.values(), ledger.bookings.values()); // autosave
        System.out.println("\n--- Booking Confirmed ---");
        printBooking(b);
        System.out.println("Use option 5 to mark payment as PAID.");
    }

    private static void viewReservation(Ledger ledger) {
        String id = readLine("Reservation ID: ");
        ledger.findBooking(id).ifPresentOrElse(
            HotelApp::printBooking,
            () -> System.out.println("Reservation not found.")
        );
    }

    private static void payReservation(Ledger ledger, FileStore store) {
        String id = readLine("Reservation ID to pay: ");
        if (ledger.markPaid(id)) {
            store.saveAll(ledger.rooms.values(), ledger.bookings.values()); // autosave
            System.out.println("Payment marked as PAID.");
        } else {
            System.out.println("Reservation not found.");
        }
    }

    private static void cancelReservation(Ledger ledger, FileStore store) {
        String id = readLine("Reservation ID to cancel: ");
        if (ledger.cancel(id)) {
            store.saveAll(ledger.rooms.values(), ledger.bookings.values()); // autosave
            System.out.println("Reservation cancelled.");
        } else {
            System.out.println("Reservation not found.");
        }
    }

    private static void listReservations(Ledger ledger) {
        if (ledger.bookings.isEmpty()) {
            System.out.println("No reservations yet.");
            return;
        }
        System.out.println("ID      | Room | Guest             | In         | Out        | Nights | Amount  | Paid");
        for (Booking b : ledger.bookings.values()) {
            System.out.printf("%-7s | %-4s | %-17s | %-10s | %-10s | %-6d | %-7.2f | %s%n",
                    b.id, b.roomId, truncate(b.guestName,17),
                    DTF.format(b.checkIn), DTF.format(b.checkOut),
                    b.nights(), b.totalAmount, b.paid ? "YES" : "NO");
        }
    }

    /* ---------- Utility ---------- */

    private static void printBooking(Booking b) {
        System.out.printf(
            "ID: %s%nRoom: %s%nGuest: %s%nCheck-in: %s%nCheck-out: %s%nNights: %d%nTotal: %.2f%nPaid: %s%n",
            b.id, b.roomId, b.guestName, DTF.format(b.checkIn), DTF.format(b.checkOut),
            b.nights(), b.totalAmount, b.paid ? "YES" : "NO"
        );
    }

    private static String readLine(String prompt) {
        System.out.print(prompt);
        return IN.nextLine();
    }

    private static int readInt(String prompt, int min, int max) {
        while (true) {
            System.out.print(prompt);
            String s = IN.nextLine().trim();
            try {
                int v = Integer.parseInt(s);
                if (v < min || v > max) throw new NumberFormatException();
                return v;
            } catch (NumberFormatException e) {
                System.out.printf("Enter an integer between %d and %d.%n", min, max);
            }
        }
    }

    private static LocalDate readDate(String prompt) {
        while (true) {
            System.out.print(prompt);
            String s = IN.nextLine().trim();
            try {
                return LocalDate.parse(s, DTF);
            } catch (Exception e) {
                System.out.println("Use format YYYY-MM-DD.");
            }
        }
    }

    private static String truncate(String s, int n) {
        if (s.length() <= n) return s;
        return s.substring(0, n - 1) + "…";
    }
}
