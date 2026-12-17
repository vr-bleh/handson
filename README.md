# Hands On (working name)

Physical interactions in VR, and on a flat screen where it makes sense. NeoForge 1.21.1; works with
[Visor](https://github.com/VisorModStudio/Visor), runs without it. Written by Claude (AI), directed by the repo owners.
Not yet reviewed line by line.

## Now (0.24.1)
- **Stats:** Speed and Strength, 1 to 10 (5 is normal). Take "Hands On Stats" from the Hands On creative tab and use
  it to open the menu. Speed: walking, and how hard you push off surfaces. Strength: how hard you pull on a
  handle (so how heavy a ship you can move, with the aero add-on), how hard you shove ships, and how hard you throw. Pulling and
  shoving double every 1.25 points: about a tenth of normal at 1, 16 times normal at 10.
- **Pushing off:** press a hand into a wall and you are pushed away from it; push down on the top of a block and
  you go up. Only ever away from the surface: you are pushed out by as far as
  your hand is pressed in, every tick (as in etho111's original), so dragging a hand along a wall does nothing. Each
  hand can push about 1.2 blocks in all and gets it back after you have stood on something for a moment (or are in
  water, on a ladder or holding a handle). A shove carries you off when you let go. After letting go of a hold you
  cannot push for a moment (longer if your hands slipped), so a push cannot catch a fall. A squeeze with the hand
  pressed on a wall never opens the menu. Breaking a block does not push you: a hand must have rested on a surface for
  4 ticks without the attack button down before it pushes, and nothing pushes while you are breaking. A gap or
  edge only makes a hold if it is within 0.3 of a block of the hand; hands pressed on a wall in the air do not rest.
- **Climbing:** press a hand into a rough surface (stairs, slabs, edges, gaps, corners; not a perfectly smooth full
  wall) and squeeze the grip to hold on. Your body is pulled so the hand stays where it gripped, in every
  direction, so moving your arm moves you. Pulling yourself up 2 blocks (measured by how far your body actually rises, so resting a hand in a wall costs nothing) tires your hands and they slip off. Hanging
  still by your arms rests them; standing on something restores them fully. Climbing and pushing stop short of a gap
  too low to stand in, instead of forcing you into a crawl.
- **Stamina bars (for testing):** a small read-out above the hotbar. Top bar: climbing stamina (green free, yellow
  gripping, red slipped). Below it: how much push each hand has left, left then right.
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
