#!/usr/bin/env python3
"""Do the worlds feel like one server?  ci/one_server_check.py [chat|rejoin]

chat:   one chat and one player list for everyone, and messages only when someone really joins or leaves.
rejoin: whoever joins is back where they logged out, as far as they may be, and otherwise in the hub with their items.
"""
import os, signal, sys, time
import plugin
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Proxy, Server, player_id

parts = sys.argv[1:] or ["chat", "rejoin"]
things = []
check = Checks()
ALEX = player_id("Alex")


def run():
    db = Database(); things.append(db); db.start()
    hub = Server("hub", 25701, [JAR, DRIVER], properties={"level-type": "tendrils\\:hub"}).behind_proxy()
    (hub.dir / "config/tendrils-common.toml").write_text("[home]\nraids = true\n")
    home = Server("home-1", 25702, [JAR, DRIVER]).behind_proxy()
    for s in (hub, home):
        things.append(s)
        s.start(wait=False)
    hub.wait_started(), home.wait_started()
    proxy = Proxy([hub, home], plugins=[plugin.OUTPUT]); things.append(proxy); proxy.start()
    alex, steve = Client("Alex", 25599, 77), Client("Steve", 25598, 78)
    things.extend([alex, steve])
    for c in (alex, steve):
        c.start()
        check(c.connect(proxy.port)["playing"], f"{c.player} joins")
        hub.wait_log(f"{c.player} joined the game", 10)
    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    net = Net(db, hub, home, proxy, alex, steve)
    if "chat" in parts:
        net.chat()
    if "rejoin" in parts:
        net.rejoin()
    check.finish()


class Net:
    joined = 0

    def __init__(self, db, hub, home, proxy, alex, steve):
        self.db, self.hub, self.home, self.proxy, self.alex, self.steve = db, hub, home, proxy, alex, steve

    def told(self, client, text, seconds=20):
        return client.wait(f"'{text}'", lambda s: any(text in c for c in s["chat"]), seconds)

    def count(self, client, text):
        return sum(text in c for c in client.send("state")["chat"])

    def forget(self):
        for c in (self.alex, self.steve):
            c.send("state")
            c.chat.clear()

    def sees(self, client, *names):
        """The player list, once it's right, or after a while."""
        try:
            client.wait("the list", lambda s: s.get("tab") == sorted(names), 10)
            return True
        except Failure as e:
            print(f"     {e}")
            return False

    def arrives(self, client, server, after):
        server.wait_log(f"{client.player} joined the game", 60, after)
        return client.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)

    def send(self, client, here, there):
        after = len(there.log())
        here.command(f"citest send {client.player} {there.name}")
        return self.arrives(client, there, after)

    def as_friend(self, client):
        self.db.sql(f"REPLACE INTO passes VALUES ('{player_id(client.player)}', '{ALEX}', TRUE, UTC_TIMESTAMP() + INTERVAL 1 MINUTE)")
        self.send(client, self.hub, self.home)

    def step_in(self, client):
        """Through the portal in the hub, like a player."""
        x, y, z = self.portal
        after = len(self.home.log())
        self.hub.command(f"tp {client.player} {x + 0.5} {y} {z + 3.5}")
        client.wait("stepping out", lambda s: abs(s["z"] - z - 3.5) < 1)
        time.sleep(0.7)
        self.hub.command(f"tp {client.player} {x + 0.5} {y} {z + 0.5}")
        return self.arrives(client, self.home, after)

    def use(self, client, item, x, y, z):
        self.hub.command(f"tp {client.player} {x + 0.5} {self.portal[1]} {self.portal[2] + 2.5} 180 30")
        self.hub.command(f"item replace entity {client.player} hotbar.0 with {item}")
        time.sleep(1)
        client.chat.clear()
        client.send(f"use {x} {y} {z}")

    def walk(self, client, x, z):
        """A flat world: the ground is at -60."""
        self.home.command(f"tp {client.player} {x + 0.5} -60 {z + 0.5}")
        client.wait("being there", lambda s: self.at(s, x, z))
        time.sleep(0.5)

    @staticmethod
    def at(s, x, z):
        return s["playing"] and abs(s["x"] - x - 0.5) < 1 and abs(s["z"] - z - 0.5) < 1

    def leave(self, client, server):
        after = len(server.log())
        client.send("leave")
        server.wait_log(f"{client.player} left the game", 20, after)

    def where(self, client):
        """Joins again, and returns the server they end up on, with their state."""
        time.sleep(max(0, self.joined + 3.5 - time.time()))      # Velocity wants 3 seconds between two
        self.joined = time.time()
        before = {s: len(s.log()) for s in (self.hub, self.home) if s.running()}
        state = client.connect(self.proxy.port)
        if not state["playing"]:
            return None, state
        time.sleep(1)
        here = [s for s, after in before.items() if f"{client.player} joined the game" in s.log()[after:]]
        return here[0] if len(here) == 1 else here, client.send("state")

    def owner_was_here(self, minutes):
        self.db.sql(f"UPDATE players SET last_seen = CURRENT_TIMESTAMP - INTERVAL {minutes} MINUTE WHERE id = '{ALEX}'")

    # ---- one chat, one list ----

    def chat(self):
        hub, home, proxy, alex, steve = self.hub, self.home, self.proxy, self.alex, self.steve
        both = "Alex", "Steve"
        check(self.count(alex, "Steve joined the game") == 1, "Alex reads once that Steve has joined", alex.chat)
        check(self.sees(alex, *both) and self.sees(steve, *both), "the player list shows both in one world")

        self.forget()
        for there, here in ((home, hub), (hub, home), (home, hub)):
            self.send(alex, here, there)
            check(self.sees(alex, *both) and self.sees(steve, *both), f"the list shows both when Alex has gone to {there.name}")
        time.sleep(2)
        check(not self.count(steve, " the game") and not self.count(alex, " the game"),
              "nobody reads that someone joined or left when they only change worlds", (steve.chat, alex.chat))
        check("Alex joined the game" in home.log() and "Alex left the game" in hub.log(), "the servers' logs still say it")

        self.forget()
        for client, words in ((alex, "hello from home ☃ \"{}"), (steve, "hello from the hub")):
            client.send("say " + words)
            for c in (alex, steve):
                self.told(c, words)
                time.sleep(0.5)
                check(self.count(c, f"<{client.player}> {words}") == 1, f"{c.player} reads once what {client.player} says", c.chat)
        steve.send("command me waves")
        self.told(alex, "* Steve waves")
        check(True, "/me works too")
        check("hello from the hub" in home.log(), "chat from other worlds is in the log")
        self.forget()
        home.command("say only for this world")
        self.told(alex, "only for this world")
        check(not self.count(steve, "only for this world"), "what a console says stays in its world")
        steve.send("command tellraw @a {\"text\":\"raw\"}")       # not an operator
        words = 'tendrils:chat|hub|minecraft:chat|"Alex"||"I give up"'
        for fake in (words, "Forward|ALL|" + words, "MessageRaw|ALL|\"I give up\"", "Connect|home-1", "ConnectOther|Alex|hub", "KickPlayer|Alex|bye"):
            steve.send("fakeproxy " + fake)
        time.sleep(3)
        check(not self.count(alex, "I give up") and not self.count(steve, "I give up") and "I give up" not in hub.log() + home.log()
              and "Steve joined" not in home.log() and alex.send("state")["playing"] and "Alex left" not in home.log()[-500:],
              "a player's game can't fake a message from a server", (alex.chat, steve.chat))

        # What's said in the hub reaches a home over one player's connection, and that may be someone who is just leaving.
        self.as_friend(steve)
        sam = Client("Sam", 25597, 79); things.append(sam); sam.start()
        check(sam.connect(proxy.port)["playing"], "a third player joins")
        check(all(self.sees(c, "Alex", "Sam", "Steve") for c in (alex, steve, sam)), "and everyone sees three")
        for goes, stays in ((alex, steve), (steve, alex)):
            self.forget()
            goes.send("slowswitch")
            home.command(f"citest send {goes.player} hub")
            for n in range(12):
                sam.send(f"say number {n}")
                time.sleep(0.3)
            time.sleep(1)
            check(stays.send("state")["chat"] == [f"<Sam> number {n}" for n in range(12)], f"{stays.player} reads everything while {goes.player} leaves", stays.chat)
            goes.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)
            print(f"     {goes.player} read {self.count(goes, '<Sam> number')} of 12 lines on the way")
            self.as_friend(goes)
            time.sleep(10)        # Minecraft throws out whoever talks too much
        sam.send("leave")
        check(self.sees(alex, *both), "the third one is gone from the list")
        self.send(steve, home, hub)

        self.forget()
        self.leave(alex, home)
        self.told(steve, "Alex left the game")
        check(self.sees(steve, "Steve"), "whoever leaves the network is gone from the list")
        self.where(alex)
        self.told(steve, "Alex joined the game")
        time.sleep(1)
        check(self.count(steve, "Alex left the game") == 1 and self.count(steve, "Alex joined the game") == 1,
              "everyone reads once that they left, and once that they joined", steve.chat)
        check(self.sees(steve, *both) and self.sees(alex, *both), "and they're on the list again")
        self.send(alex, home, hub)
        check("Exception" not in proxy.log(), "the proxy had no errors", [l for l in proxy.log().splitlines() if "xception" in l][:3])

    # ---- back where they were ----

    def rejoin(self):
        hub, home, proxy, alex, steve = self.hub, self.home, self.proxy, self.alex, self.steve
        x, y, z = hub.hub_spawn()
        self.portal = x + 30, y, z
        hub.command(f"fill {x + 25} {y - 1} {z - 5} {x + 39} {y - 1} {z + 5} end_stone")
        hub.command(f"fill {x + 25} {y} {z - 5} {x + 39} {y + 5} {z + 5} air")
        self.use(alex, "tendrils:rift_key", x + 30, y - 1, z)
        self.told(alex, "The portal to your world is open")

        # ---- the owner ----
        self.leave(alex, hub)
        here, s = self.where(alex)
        check(here is hub and abs(s["x"] - x - 30.5) < 2, "whoever logs out in the hub is back in the same spot there", s)
        self.step_in(alex)
        self.walk(alex, 40, -12)
        self.leave(alex, home)
        here, s = self.where(alex)
        check(here is home and self.at(s, 40, -12), "the owner logs out at home, and is back there in the same spot", s)
        home.command("execute in minecraft:the_nether run forceload add 5 5")
        time.sleep(3)
        home.command("execute in minecraft:the_nether run fill 3 199 3 8 199 8 stone", "Successfully filled")
        home.command("execute in minecraft:the_nether run tp Alex 5.5 200 5.5")
        alex.wait("the Nether", lambda s: s.get("dimension") == "minecraft:the_nether" and s["screen"] is None)
        time.sleep(1)
        time.sleep(3.5)
        alex.send("leave")
        here, s = self.where(alex)          # at once, before anything was saved
        check(here is home and s["dimension"] == "minecraft:the_nether" and self.at(s, 5, 5), "also in another dimension, and at once", s)
        home.command("execute in minecraft:overworld run tp Alex 40.5 -60 -11.5")

        # ---- a raider ----
        s = self.step_in(steve)
        home.wait_log("Steve came in as a raider", 10)
        self.walk(steve, -30, 25)
        home.command("give Steve diamond 5", "Gave 5")
        self.leave(steve, home)
        self.forget()
        here, s = self.where(steve)
        check(here is home and self.at(s, -30, 25), "a raider who logs out is back in the raid, in the same spot", s)
        check(s["items"].get("minecraft:diamond") == 5, "with what they took", s["items"])
        check(not self.count(alex, "come through your portal"), "the owner isn't told that they came through the portal again", alex.chat)
        steve.chat.clear()
        steve.send("command list")
        self.told(steve, "Commands don't work in someone else's world")
        check(True, "and they're still a raider")
        self.leave(steve, home)
        self.leave(alex, home)
        self.owner_was_here(3)
        here, s = self.where(steve)
        check(here is home and self.at(s, -30, 25), "also when the owner left 3 minutes ago", s)
        self.leave(steve, home)
        self.owner_was_here(6)
        here, s = self.where(steve)
        check(here is hub and s["items"].get("minecraft:diamond") == 5, "after 6 minutes the raid is over: they're in the hub, with what they took", s)
        self.told(steve, "You're in the shared world now. That raid is over")
        check(True, "and they're told why")
        before = len(home.log())
        self.leave(steve, hub)
        here, s = self.where(steve)
        check(here is hub and "Steve" not in home.log()[before:], "from then on they join in the hub", s)

        here, s = self.where(alex)
        check(here is home and self.at(s, 40, -12), "the owner is where they were", s)
        self.step_in(steve)
        self.leave(steve, home)
        self.leave(alex, home)
        self.owner_was_here(6)
        time.sleep(12)
        self.where(alex)
        here, s = self.where(steve)
        check(here is hub, "a raider can't wait inside until the owner is back: that raid is over too", s)
        self.told(steve, "That raid is over")
        self.step_in(steve)
        self.leave(steve, home)
        config = hub.dir / "config/tendrils-common.toml"
        config.write_text(config.read_text().replace("raids = true", "raids = false"))
        hub.command("forceload query")
        time.sleep(8)
        here, s = self.where(steve)
        check(here is hub, "without raids there's no raid to come back to", s)

        # Someone who only was there once can't use that.
        before = len(hub.log())
        hub.command("citest connect Steve home-1")
        self.told(steve, "The only way into that world is its portal")
        check(steve.send("state")["playing"], "a visit that's over doesn't open the door")

        # ---- a friend ----
        self.send(alex, home, hub)
        self.use(alex, "tendrils:rift_charm", *self.portal)
        self.told(alex, "Whoever carries this charm can go through")
        hub.command("item replace entity Steve hotbar.0 from entity Alex hotbar.0")
        hub.command("clear Alex")
        self.step_in(steve)
        self.walk(steve, -50, 8)
        home.command("clear Steve tendrils:rift_charm", "Removed")
        self.leave(steve, home)
        self.leave(alex, hub)
        self.owner_was_here(60)
        here, s = self.where(steve)
        check(here is home and self.at(s, -50, 8), "a friend who came with a charm is back in the same spot, also while the owner is away", s)
        self.leave(steve, home)
        self.where(alex)
        alex.chat.clear()
        self.use(alex, "tendrils:rift_key", x + 35, y - 1, z)
        self.told(alex, "its charms are useless now")
        here, s = self.where(steve)
        check(here is hub, "unless the owner has made those charms useless", s)
        self.told(steve, "The Rift Charm you came with doesn't work any more")

        # ---- a home that isn't there ----
        self.send(alex, hub, home)
        self.walk(alex, 60, 60)
        home.command("give Alex gold_ingot 3", "Gave 3")
        self.leave(alex, home)
        home.stop()
        self.forget()
        here, s = self.where(alex)
        check(here is hub and s["items"].get("minecraft:gold_ingot") == 3, "if their home isn't running, they join in the hub with their items", s)
        self.told(alex, "You're in the shared world now. The one you were in isn't running")
        self.told(steve, "Alex joined the game")
        time.sleep(1)
        check(self.count(steve, "Alex joined the game") == 1, "the others read it once", steve.chat)
        home.start()
        time.sleep(2)
        s = self.send(alex, hub, home)
        check(self.at(s, 60, 60), "and at home they're where they were", s)

        proxy.kill()
        s = alex.wait("losing the connection", lambda s: "disconnected" in s, 40)
        home.wait_log("Alex left the game", 40)
        proxy.start()
        here, s = self.where(alex)
        check(here is home and self.at(s, 60, 60), "the proxy still knows it after a crash", s)

        self.leave(alex, home)
        time.sleep(1)
        os.killpg(home.process.pid, signal.SIGSTOP)
        here, s = self.where(alex)
        os.killpg(home.process.pid, signal.SIGCONT)
        check(here is hub, "if their home doesn't answer, they join in the hub", s)
        time.sleep(7)         # until the home has said that it's running
        self.send(alex, hub, home)
        self.leave(alex, home)
        time.sleep(1)
        home.command("citest hang 50")
        here, s = self.where(alex)
        check("disconnected" in s, "a home that hangs, but still takes connections, gets one try", s)
        here, s = self.where(alex)
        check(here is hub, "and the next time they join in the hub", s)
        home.command("list", "There are", 60)
        time.sleep(7)

        # ---- the wrong version, where the first server is a home ----
        self.send(alex, hub, home)
        self.leave(alex, home)
        alex.kill()
        old = Client("Alex", 25599, 80, pack_version="8.7"); things.append(old); old.start()
        s = old.connect(proxy.port)
        check("8.7" in s.get("disconnected", "") and "8.8" in s["disconnected"], "someone with the wrong version reads that, and nothing else", s)
        print("     " + repr(s.get("disconnected")))


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
