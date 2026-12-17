# Hands On (working name)

Physical interactions in VR, and on a flat screen where it makes sense. NeoForge 1.21.1; works with
[Visor](https://github.com/VisorModStudio/Visor), runs without it. Written by Claude (AI), directed by the repo owners.
Not yet reviewed line by line.

## Now (0.42.3)
- **Taps no longer send a book out of the shelf:** (1) a loose box thin-wall escape is fixed: after a point had gone more than half
  way into a thin wall (a shelf post) it took the far side, and the book with it, so it went straight through the post;
  (2) a hand pressing a book into a board or wall can no longer lift it back out of the wall, or push the other way with
  a plate's flat normal when the middle of the hand was inside a box; (3) a book lying in a recess keeps less speed, so a
  knock moves it a little instead of sliding it out; (4) the most any one correction can lift a body in a step is 2 cm.
- **A held box is a box:** a held book, block or tool used to be tested against walls only by eight points on a ring round its
  middle, so its corners, thickness and faces went into walls (a book could be pushed into the shelf's board or post). It is
  now filled with balls over its whole outside, so none of it passes through. Discs keep their rim.
- A book lying in a chiseled bookshelf recess is no longer drawn black: inside a solid block the light of the open front is used.
- **No more slotting:** books are never put into or pulled out of a shelf slot by hand (that part, and the slide along the slot,
  is gone). A book is always a physical object: put it into a recess and it rests on the board and counts towards the
  shelf's signal; take it by grabbing it like any object. The game's own way (right-click, hoppers) still fills the six
  slots, and those books are drawn with the same models. Books are 65% of a shelf book (up from 50%).
- **Books rest in the shelf, and count:** a chiseled bookshelf is hollow for loose objects and hands now (boards, posts, a back,
  six-deep recesses), so a book put deep into a recess lies on the board. Let go near the front and it goes into the slot as
  before. Each book object at rest in a recess adds one to the shelf's comparator signal (the game's own value plus the resting
  books, up to 15); it follows as books come to rest, move or leave.
- **The shelf has its own books:** the mod replaces the chiseled bookshelf's model (real recesses) and the six slot books
  with the same small books as the objects (same six kinds, colours, and size), standing on the boards. The "Better
  Bookshelves 3D" pack is no longer needed (switch it off: it would override these). Next: books that rest in the shelf as objects
  and count towards its redstone signal.
- **Six kinds of book:** like the six books of a chiseled bookshelf (a short teal one and a short brown one, a wide red-and-gold
  band on teal and blue, one thin gold band on green, a high one on pink, none on purple). A book pulled from a slot is
  that slot's kind (and height, for collisions); any other book is one of the six by its identity. The kind is the column
  of `books.png`; `books.json` lists the model of each kind and each item's row (own colours, or grey with a tint).
- **Book looks are data:** a book object is drawn from an ordinary block model (`assets/handson/models/book/*.json`, made in
  Blockbench; the pages are set in from the open side) and `assets/handson/books.json`, which gives each kind of book a model and a
  cell of the picture (`textures/block/book/books.png`, 16 by 12 pixel cells), a colour for each enchantment, and
  `draw_offset_px` (default 2 pixels up). A resource pack can replace any of them. Editable copies are in `art-for-books/`.
- **Books are 3D boxes:** a book object (anything in the `bookshelf_books` tag) is drawn as a box the size of a shelf book (4 by 6
  by 6 sixteenths, spine out) in the shelf's own book colours, and collides as that box, so it looks like the book in
  the shelf the whole way out of it.
- **3D bookshelf pull-out:** with the "Better Bookshelves 3D" resource pack (or any pack whose books sit 6/16 deep in the slot) a
  book is pulled out of its slot: squeeze at the slot, the book stays in the slot's line and slides out as you pull your
  hand back, and once it is clear (38 cm) it is held where it is. Let go before that and it goes back in its slot. The
  slot positions and depth are taken from that pack's models.
- **Lecterns and decorated pots (step C):** let go of a book above a lectern and it goes on it; let go of anything above a decorated
  pot and it goes in (stacking like the game, one at a time). A free hand over the lectern's book, or into the pot, takes
  one out as a held object.
- **Chiseled bookshelf (step C):** books (the game's `bookshelf_books` tag) are objects now. Let go of a book in front of a free slot
  and it goes in that slot; squeeze with a free hand at a book in a slot and it comes out as a held object. The six slots
  are the game's own (two rows of three on the front), worked out from where the hand is.
- **Item frames (step C, first socket):** let go of an object next to an empty item frame and it goes in; squeeze with a free
  hand at a frame and what hangs in it comes out as a held object (the Visor way). Frames take any object. The code is in
  `Sockets`; the jukebox still has its own slot and will move onto the same idea.
- **Grab anywhere:** a tool grabbed away from the grip point is held where the hand touched it, drawn as the object. Held the
  Visor way (from the hotbar, pulled in, or at the grip point) Visor draws the real item, so a bow shows its arrow.
- Blocks in your hand (before you squeeze) are drawn as Visor always draws them, not at the object size.
- Grabbing and dropping a tool fast no longer hides it for a moment.
- **Boxes and touching:** blocks, tools and other non-discs now collide as rectangles (not ovals), and a hand touching
  anywhere along an object's surface can take it, not only near its middle.
- **Held the way Visor holds it:** an object of a tool, bow, food or block is held exactly as Visor holds that item (its
  own pose, from Visor itself, mod items included), at the scale Visor draws it, so it looks and feels the same as the
  item in your hand and sits the same when you put it down. Grabbed close to where Visor has the hand on it, or pulled
  in from far away, it comes to that grip; touched elsewhere, it is held where you touched it. Discs keep the rim grip.
- **Tools, bows and food look exactly as Visor holds them:** the real item in the hand is drawn by Visor (its own pose, the
  nocked arrow, the crosshair) and the object is not drawn for you. Others still see the object. Discs and blocks are drawn
  as objects.
- **Blocks, food and bows are objects too:** every block, every food and every bow or crossbow can be grabbed like a tool
  (the tag `handson:not_objects` removes any item from that, and holds the Stats menu item). With a free left-hand slot
  chosen in Visor, the real item is in that hand too. If the left hand has no slot, an action-bar message says so.
- **Stats:** Speed and Strength, 1 to 10 (5 is normal). Take "Hands On Stats" from the Hands On creative tab and use
  it to open the menu. Speed: walking, and how fast climbing pulls you. Strength: how hard you pull on a
  handle (so how heavy a ship you can move, with the aero add-on), how hard you shove ships, and how hard you throw. Pulling and
  shoving double every 1.25 points: about a tenth of normal at 1, 16 times normal at 10.
- **Climbing:** press a hand into a rough surface (stairs, slabs, edges, gaps, corners; not a perfectly smooth full
  wall) and squeeze the grip to hold on. Your body is pulled so the hand stays where it gripped, in every
  direction, so moving your arm moves you. Pulling yourself up 2 blocks (measured by how far your body actually rises, so resting a hand in a wall costs nothing) tires your hands and they slip off. Hanging
  still by your arms rests them; standing on something restores them fully. Which blocks can be held is two tags you can edit with a data pack: `handson:holds` (always, such as cobblestone,
  bricks, logs, stairs, slabs, walls, fences, ladders and vines) and `handson:slippery` (never, such as ice, glass and
  polished stone). Any other block can be held only by a gap or edge within 0.3 of a block of the hand, so plain stone
  walls are smooth and stone with a ledge is not. Ladders, vines and other climbable blocks never tire the hands. Taking hold knocks on whatever you grabbed, and hands giving out scrape it low. Climbing stops short of a gap
  too low to stand in, instead of forcing you into a crawl.
- **Stamina bars (for testing):** a small bar above the hotbar: climbing stamina (green free, yellow
  gripping, red slipped). 
- **Ships:** on its own, Hands On knows only the plain world. The add-on
  [Hands On: Aeronautics](https://github.com/vr-bleh/handson-aero) teaches it about Create Aeronautics ships (hanging
  from their handles, shoving them). Other add-ons can do the same through `ShipFrames`.
- A music disc you let go of stays in the world: it never despawns and walking over it does not pick it up.
- Discs have rigid-body physics: they land on their rim and topple, roll, tip off edges, stand upright (let go
  gently and nearly upright and it is straightened for you) and can be thrown. They leave the hand at its angle
  and with its twist, and come to rest however they fall. In VR, hitting a disc does not take it (a throw would).
- **Holding (prototype):** a disc in your VR hand is the same size as in the world and stays where you took hold of it (from the
  hotbar or a far grab it is held by the rim).
- A held disc is the same object as a lying one, not an inventory item. Your own screen pins it to your hand,
  so grabbing and letting go swap nothing. Reach for it with your other hand to pass it over.
- Open your grip over your shoulder to put it in your inventory. A disc from the hotbar becomes a held object
  when you squeeze.
- Whoever throws something is in charge of it: their game alone simulates it, and whatever it knocks, and sends
  the server where it is (`Flight`). The server only checks it is plausible and passes it on, and takes over
  again when it stops, when someone grabs it, or if the thrower goes quiet. One simulation, so no jumps.
- Your hands stop at surfaces and are never moved inside them or jumped about: held back, they travel back to
  the controller. A tap in the controller marks the contact (`HandBody`).
- The arms drawn are Visor's own. (Two-part arms with elbows were tried in 0.10 and dropped: they looked worse.)
- Hand and forearm touch loose objects, so a disc can lie on your arm.
- **Objects (any item):** what can be grabbed, thrown and put down as a physical object is the item tag
  `handson:placeable`: music discs, swords, pickaxes, axes, shovels, hoes and sticks to start with. Add any item or
  tag to it with a data pack. The size and shape come from the item: a disc is an oval plate, a tool a big flat
  plate, a block (add `#minecraft:planks` to the tag to see) a small cube, anything else a small flat plate, each held
  by its edge at its own distance from the hand. With one of these in your hand, the grip takes it out as an object (as
  it does for discs), and dropping it in VR leaves it at your hand.
  **Using what you hold:** in VR, while you hold an object in your main hand, the real item sits in that hand too
  (hidden, so only the object is seen). The game's own use just works: swing, mine, eat, place a block, with the trigger,
  and wear, enchantments and name stay as they are. Eating or placing it uses it up and the object goes with it; letting
  go gives the object back its item. Nothing is saved twice: a held object is not saved with the world, and if you log
  out, die or change world the item stays yours. If the hand slot is not empty or the stack has more than one, or in the
  off hand, there is no real item in the hand and the trigger instead swaps the object in for the use and out again.
  Tools sit exactly as the game draws a handheld item in a VR hand (and are left to the game while still in your
  hand), with your hand on the handle. **Mod items** work the same way with nothing to do: a
  tool made with the game's tool data, a bow or a block item gets its shape automatically, anything else is a small
  flat plate, and each item keeps all its data (enchantments, damage, custom data) while it is an object. To fix a
  shape, put the item in one of the tags `handson:shape_tool`, `shape_block`, `shape_small` or `shape_disc`, and to let
  it be picked up, in `handson:placeable` (which already takes `#c:tools` where it exists). Only music discs go into a jukebox.
- **Jukebox:** hold a disc upright over the slot of an empty one (it does not turn itself for you) and push it down and it goes in as far as you push,
  and plays once it is all the way in. Let go part way and it stands there; grab it, or push it on with a hand.
  Hit the top to pop the record back up halfway, the same way round as it went in; one you pushed in also comes up when its song ends.
  Walking into a jukebox does not step you up onto it.
- Feel: controller buzzes (grab, line-up, each notch pushed in, click home), quiet game sounds when a disc knocks
  into things or the slot clicks, and a squeeze made a moment early still catches a flying disc.
- Creatures are solid to discs, and the thrower's own screen has the same things in the way as the server.
- All loose objects are simulated together (`PhysicsWorld`) and trade momentum.
- VR hands are physical: they nudge and flick discs, and a disc can rest on a hand.
  It rebuilds Visor 0.6.1's own hand transforms to do this, so a Visor update may need `HeldDiscPose` updated.
- **VR grab:** reach for a disc, or point at one up to 3 blocks away, with an empty hand; it gets an outline. Squeeze
  grip to take it: up close it is in your hand at once, from further it flies over (keep squeezing). Open your grip
  to let go. Grip still opens Visor's hotbar otherwise.
- A disc already in your hand (from the hotbar): squeeze and open the grip to put it down.
- Use a placed disc to take it back (on a flat screen, hitting works too). Flat screen: sneak and drop to place one.
- Which items do this: the tag `handson:placeable` (music discs for now).

## Add-ons
- `dev.lumaria.handson.api.ShipFrames`: how things that move are found and held. Implement it and pass it to
  `Ships.use(...)` once, in your mod's constructor. Without one, hands hold only plain blocks.
- `client.HandRay.main`: where the main hand points, for add-ons that need an aim.
- `Hold.sendHeft(player, share)`: tell a player how much of a pull is theirs (skipped for games that cannot take it).

## Using the grabbing and physics in another mod (for the menu)
- `dev.lumaria.handson.api.Grabbable`: implement it on any entity and the grip, aiming and outline work for it.
  `grab` is called on the server when a hand closes on it.
- `dev.lumaria.handson.api.PhysicsEntity`: extend it for the physics (shape and motion are in `DiscBody`, an oval
  plate for now; positions are the middle of the object), `touch` for other things that shove it, throwing (`setDeltaMovement`) and
  `pullTo(player, hand)` (`reachedHand` is called when it arrives) and holding: `hold`, `release`, `inHand`; say
  what putting it away does in `stow`.
- `HeldGrip`: where a held object sits in the hand; `Grabbable.grab` is given it for a close grab.
- `PlacedItem` is the worked example of all of these.
- Grip handling lives in `client/VisorGrab` (client) and `Grip` (the packet the server checks).
- This is new and may still change shape. Say what the menu needs that it lacks, for example things that float
  instead of fall, or are held without becoming an item.

## Next
0. Far grab should feel more like Bonelab (currently it just flies over).
1. Hold things that are not discs.

## License
[PolyForm Noncommercial 1.0.0](LICENSE). You may use, change and share this code for any non-commercial purpose.
You may not use it to make money (selling it, or putting it in a paid product or paid service).
**Credit:** keep the `Required Notice:` line at the top of `LICENSE` with any copy of the code, and please say
"Hands On by FEARmedusa55 / vr-bleh" wherever you show it. Commercial use needs separate permission.
Visor is not included and has its own license (MPL-2.0).

## Build
Java 21. Put the Visor jar (0.6.1, NeoForge 1.21.1) and the Sable jar (2.0.6) with its nested
`sable-companion-common` jar in `libs/`; they are not included here. Both are optional at run time.
`gradlew build` makes the jar, `gradlew runGameTestServer` runs the tests.

## Finding out what it costs
Set `profile=true` in `config/handson.properties` (it appears after the first launch), restart, and every 30 seconds the
game log gets lines like `Hands On profile: hand.collision n=... avg=... us worst=... us`. The names: `hand.collision`
(your hands against blocks, per frame), `grab.tick` and `climb.tick` (per tick), `blocks.query` (block lookups for
hands), `server.hand` (the server's check of a player's hand), `physics.tick` (all object physics) and
`disc.find` / `disc.solve` (inside it). Off by default, and free when off.

## Later ideas
- Turn the item in an item frame by pushing it.
- Use the same "resting objects count" idea for other blocks (a lectern, a jukebox shelf, a barrel).
- Move the jukebox onto the same socket code as frames, shelves, lecterns and pots.
- A Bonelab-style pull with a marked grip point that is easier to grab.

- Shelf books that match the objects: cut each shelf book's spine and sides out of the game's two shelf pictures and put
  them on the book models (edges, tops and bottoms made up from them), or replace the six slot models, so a book in a slot
  and the same book pulled out look the same.

## Known issues (not fixed yet)
- **Collision vs. shape:** the hit box (a flat rectangle per object) decides whether an object fits somewhere, but the drawn
  item can be a different shape (a tool's blade is a diagonal, not the whole square), so something that would visibly fit
  through a gap or into a spot is stopped. Found 17 Dec 2026 in VR.
- **Bow:** works with the real item in the hand but is not right yet (reported "to a degree": no problem listed beyond that).
- **Rare test flake:** one run in about six, a physics gametest (a disc's height after landing) fails; passes on rerun.
