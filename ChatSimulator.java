import java.util.Random;

// ===============================
// Interfaces & Abstract Classes
// ===============================

interface Joinable {
    boolean joinRoom(ChatRoom room);
    void leaveRoom();
}

// Abstract participant that runs in its own thread
abstract class Participant implements Runnable, Joinable {
    protected String username;
    protected volatile boolean running = true;
    protected ChatRoom currentRoom; // nullable until join
    protected String[] script;      // messages this participant will send automatically
    protected int delayMinMs;
    protected int delayMaxMs;

    public Participant(String username, String[] script, int delayMinMs, int delayMaxMs) {
        username = (username == null || username.trim().isEmpty()) ? "anon" : username.trim();
        this.username = username;
        this.script = script == null ? new String[0] : script;
        this.delayMinMs = Math.max(50, delayMinMs);
        this.delayMaxMs = Math.max(this.delayMinMs + 1, delayMaxMs);
    }

    public String getUsername() { return username; }

    public void stop() { running = false; }

    @Override
    public boolean joinRoom(ChatRoom room) {
        if (room == null) return false;
        boolean ok = room.addParticipant(this);
        if (ok) currentRoom = room;
        return ok;
    }

    @Override
    public void leaveRoom() {
        ChatRoom r = currentRoom;
        if (r != null) {
            r.removeParticipant(this);
            currentRoom = null;
        }
    }

    // Participants send messages by delegating to the room
    public void sendMessage(String text) {
        ChatRoom r = currentRoom;
        if (r == null) return; // not in a room
        r.broadcast(this, text);
    }

    // Each subclass can implement its own behavior before/after sending
    protected abstract String decorateOutgoing(String text);

    @Override
    public void run() {
        Random rng = new Random();
        try {
            for (int i = 0; running && i < script.length; i++) {
                // Simulate thinking/typing time
                int wait = delayMinMs + rng.nextInt(delayMaxMs - delayMinMs);
                Thread.sleep(wait);
                sendMessage(decorateOutgoing(script[i]));
            }
        } catch (InterruptedException ie) {
            // Thread interrupted: stop gracefully
            running = false;
        } catch (Exception ex) {
            // Any unexpected error shouldn't crash the whole app
            ChatRoom r = currentRoom;
            if (r != null) r.logError("Participant '" + username + "' error: " + ex.getMessage());
        }
    }
}

// Regular user
class User extends Participant {
    public User(String username, String[] script, int delayMinMs, int delayMaxMs) {
        super(username, script, delayMinMs, delayMaxMs);
    }

    @Override
    protected String decorateOutgoing(String text) {
        return text; // no decoration
    }
}

// Admin with special powers
class Admin extends Participant {
    public Admin(String username, String[] script, int delayMinMs, int delayMaxMs) {
        super(username, script, delayMinMs, delayMaxMs);
    }

    // Admin ability: kick a participant by name
    public boolean kick(String targetName) {
        ChatRoom r = currentRoom;
        if (r == null) return false;
        return r.kickByName(this, targetName);
    }

    @Override
    protected String decorateOutgoing(String text) {
        return "[ADMIN] " + text;
    }
}

// ===============================
// Chat Room (synchronized broadcast)
// ===============================

class ChatRoom {
    public static final int MAX_PARTICIPANTS = 16; // capacity limit (array-based)

    // Inner Message class (to showcase inner classes)
    class Message {
        final long timestamp;
        final String sender;
        final String text;
        Message(String sender, String text) {
            this.timestamp = System.currentTimeMillis();
            this.sender = sender;
            this.text = text;
        }
        String pretty() {
            return String.format("[%tT] %s: %s", timestamp, sender, text);
        }
    }

    private final String roomName;
    private final Participant[] participants = new Participant[MAX_PARTICIPANTS];
    private int count = 0;

    public ChatRoom(String roomName) {
        roomName = (roomName == null || roomName.isEmpty()) ? "room" : roomName;
        this.roomName = roomName;
    }

    public String getRoomName() { return roomName; }

    // Add participant (thread-safe)
    public synchronized boolean addParticipant(Participant p) {
        if (p == null) return false;
        if (count >= MAX_PARTICIPANTS) {
            log("Room full. Cannot add " + p.getUsername());
            return false;
        }
        // prevent duplicates
        for (int i = 0; i < count; i++) {
            if (participants[i] == p || participants[i].getUsername().equalsIgnoreCase(p.getUsername())) {
                log("User already in room: " + p.getUsername());
                return false;
            }
        }
        participants[count++] = p;
        broadcastSystem(p.getUsername() + " joined the room");
        return true;
    }

    // Remove participant (thread-safe)
    public synchronized void removeParticipant(Participant p) {
        if (p == null) return;
        for (int i = 0; i < count; i++) {
            if (participants[i] == p) {
                String name = participants[i].getUsername();
                // shift left
                for (int j = i; j < count - 1; j++) participants[j] = participants[j + 1];
                participants[--count] = null;
                broadcastSystem(name + " left the room");
                return;
            }
        }
    }

    // Admin-only kick
    public synchronized boolean kickByName(Admin admin, String targetName) {
        if (admin == null || targetName == null) return false;
        for (int i = 0; i < count; i++) {
            Participant p = participants[i];
            if (p != null && p.getUsername().equalsIgnoreCase(targetName)) {
                if (p == admin) {
                    log("Admin cannot kick self.");
                    return false;
                }
                broadcastSystem("Admin " + admin.getUsername() + " kicked " + p.getUsername());
                // stop and remove
                p.stop();
                for (int j = i; j < count - 1; j++) participants[j] = participants[j + 1];
                participants[--count] = null;
                return true;
            }
        }
        log("Kick failed. No user named: " + targetName);
        return false;
    }

    // Broadcast from a user (thread-safe to avoid interleaving)
    public synchronized void broadcast(Participant sender, String text) {
        if (sender == null || text == null) return;
        Message m = new Message(sender.getUsername(), text);
        System.out.println("[" + roomName + "] " + m.pretty());
    }

    // System messages
    private synchronized void broadcastSystem(String text) {
        Message m = new Message("SYSTEM", text);
        System.out.println("[" + roomName + "] " + m.pretty());
    }

    // Error logging
    public synchronized void logError(String text) {
        System.err.println("[" + roomName + "] ERROR: " + text);
    }

    public synchronized void log(String text) {
        System.out.println("[" + roomName + "] " + text);
    }
}

// ===============================
// Demo Runner
// ===============================

public class ChatSimulator {
    public static void main(String[] args) throws InterruptedException {
        ChatRoom room = new ChatRoom("#general");

        // Scripts (what each participant will say automatically)
        String[] aliceLines = {
            "hey everyone!", "anyone up for a quick code review?", "I can share my screen.",
            "btw, remember to push your changes", "done for the day, bye!"
        };
        String[] bobLines = {
            "hi Alice!", "yeah, I can review.", "drop the link", "looks good to me", "cya!"
        };
        String[] adminLines = { "Welcome to #general", "Keep chat friendly.", "Kicking idle users in 5s" };

        User alice = new User("Alice", aliceLines, 200, 600);
        User bob   = new User("Bob", bobLines, 250, 700);
        Admin mod  = new Admin("Mod", adminLines, 400, 900);

        // Join room
        alice.joinRoom(room);
        bob.joinRoom(room);
        mod.joinRoom(room);

        // Start threads
        Thread tAlice = new Thread(alice, "Alice-Thread");
        Thread tBob   = new Thread(bob,   "Bob-Thread");
        Thread tMod   = new Thread(mod,   "Admin-Thread");
        tAlice.start();
        tBob.start();
        tMod.start();

        // Admin action after a while: kick Bob (demo of admin power)
        Thread.sleep(5000);
        mod.kick("Bob");

        // Let chat run a bit more
        Thread.sleep(4000);

        // Graceful shutdown
        alice.stop();
        bob.stop();
        mod.stop();

        // Wait for threads to finish
        tAlice.join();
        tBob.join();
        tMod.join();

        // Leave room (optional cleanup messages)
        alice.leaveRoom();
        bob.leaveRoom();
        mod.leaveRoom();

        room.log("Chat session ended.");
    }
}
