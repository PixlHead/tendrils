package dev.tendrils.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import org.junit.jupiter.api.Test;

class LuggageTest {
    private static CompoundTag tag(String text) throws Exception {
        return TagParser.parseTag(text);
    }

    @Test
    void itemsTravelAndPlacesStay() throws Exception {
        CompoundTag packed = Luggage.pack(tag("{Pos:[1d,2d,3d],Dimension:'a',SpawnX:5,XpLevel:7,Inventory:[{Slot:0b,id:'x',count:1}],"
                + "'some:mod':{bag:1},NeoForgeData:{other:1,PlayerPersisted:{tendrils_stay:[I;1,2,3,4],mod_thing:2}}}"));
        assertEquals(tag("{XpLevel:7,Inventory:[{Slot:0b,id:'x',count:1}],'some:mod':{bag:1},"
                + "NeoForgeData:{other:1,PlayerPersisted:{mod_thing:2}}}"), packed);
        CompoundTag here = tag("{Pos:[9d,9d,9d],XpLevel:1,Inventory:[{Slot:0b,id:'old',count:1}],"
                + "NeoForgeData:{PlayerPersisted:{tendrils_arrived:1b,mod_thing:1}}}");
        assertEquals(tag("{Pos:[9d,9d,9d],XpLevel:7,Inventory:[{Slot:0b,id:'x',count:1}],'some:mod':{bag:1},"
                + "NeoForgeData:{other:1,PlayerPersisted:{mod_thing:2,tendrils_arrived:1b}}}"), Luggage.unpack(packed, here));
    }

    @Test
    void knowsWhichStayAFileIsFrom() throws Exception {
        CompoundTag file = tag("{NeoForgeData:{PlayerPersisted:{tendrils_stay:[I;0,0,0,5],tendrils_left:1b}}}");
        assertEquals(new UUID(0, 5), Luggage.stay(file));
        assertTrue(Luggage.left(file));
        assertNull(Luggage.stay(tag("{}")));
        assertFalse(Luggage.left(tag("{}")));
    }

    @Test
    void takesOutWholeItemsOnly() throws Exception {
        CompoundTag player = tag("{Inventory:[{Slot:0b,id:'box',count:1,components:{in:[{item:{id:'egg',count:1}}]}},{Slot:1b,id:'stone',count:2}],"
                + "curios:{Stacks:{Items:[{Slot:0,id:'bag',count:1,components:{'a:linked':1}}]}},active_effects:[{id:'egg',duration:5}]}");
        List<CompoundTag> taken = Luggage.takeOut(player, item -> Luggage.mentions(item, Set.of("egg", "a:linked")));
        assertEquals(Set.of("box", "bag"), new HashSet<>(taken.stream().map(t -> t.getString("id")).toList()));
        assertEquals(tag("{Inventory:[{Slot:1b,id:'stone',count:2}],curios:{Stacks:{Items:[]}},active_effects:[{id:'egg',duration:5}]}"), player);
    }

    @Test
    void findsIdsHoweverDeep() throws Exception {
        Set<UUID> found = new HashSet<>();
        Luggage.findIds(tag("{a:[{b:{'m:id':[I;0,0,0,1]}}],c:[[{'m:id':'00000000-0000-0000-0000-000000000002'}]],'m:id':'nothing'}"),
                Set.of("m:id"), (name, id) -> found.add(id));
        assertEquals(Set.of(new UUID(0, 1), new UUID(0, 2)), found);
    }

    @Test
    void survivesTheDatabase() throws Exception {
        CompoundTag root = tag("{player:{a:1},contents:{}}");
        assertEquals(root, Luggage.read(Luggage.write(root)));
    }
}
