# RMS-FBX

A read-only FBX viewer integrated into [Retera Model Studio](https://github.com/Retera/ReterasModelStudio). Built from Retera's master at [e0c0dc34](https://github.com/Retera/ReterasModelStudio/commit/e0c0dc341c7105f1c9dd092bd7755a04136b598c).

![Scout in the FBX viewer at the midpoint of its animation](docs/FBX-Viewer.png)

## Open a model

- On Windows, extract the entire packaged build and run **FBX-Viewer.cmd**. The preview runs without Warcraft III. Try **Open animated example** and press **Play**.
- For the full editor, launch **Retera-Model-Studio.cmd**. Use **File → Open**, **File → FBX Viewer**, or drag an FBX onto the editor. Opening an FBX launches its own window and keeps the active editable model intact.
- Drag to orbit, right-drag or Shift-drag to pan, and scroll to zoom. Press **F** to reset. Toggle individual meshes, the grid or the rig. Select a clip, use the scrubber, or press **Space** in the viewport to play or pause.

ASCII and binary polygon meshes are supported, including instances, node transforms, UV seams, diffuse and base-color textures, and skinned animation clips. The viewer uses the first UV set and approximates surface shading. Embedded PNG/JPEGs and local images in or below the FBX folder are supported. If a referenced image is missing, try putting a copy beside the FBX or in its textures folder. Missing maps fall back to the material color.

This viewer does not write FBX, convert to MDX, reproduce full shader graphs, or load external geometry caches. Rendering runs on the CPU. The preview limit is two million triangles including instances, with additional memory limits on scene data and texture decoding.

## Build from source

Use a 64-bit JDK 17 and a C11 compiler. On Windows use an x64 Native Tools prompt for Visual Studio 2022 with the C++ build tools. On Linux install a C compiler and standard development headers. Use the Gradle wrapper at the repository root, substituting `gradlew.bat` on Windows.

```sh
./gradlew :matrixeater:check :matrixeater:installDist
./gradlew :matrixeater:run --args="--fbx samples/Scout.fbx"
```

The installed program lives in `matrixeater/build/install/drms`. Run its `bin/drms` or `bin/drms.bat` with `--fbx` for the viewer, a path ending in `.fbx` for a direct preview, or no arguments for the full editor. To assemble a portable Windows folder from a Windows build, copy its `lib` directory alongside the contents of `windows`, the `samples` folder, the RMS and ufbx licenses, and a Windows x64 Temurin 17 JRE under `runtime`.

The [native adapter](matrixeater/native/fbx.c) uses vendored [ufbx 0.25.0](matrixeater/native/ufbx) under its MIT license. Gradle builds the host library and puts it in the application JAR. The [headless preview tests](matrixeater/test/com/matrixeater/fbx/ViewerTest.java) exercise both included original fixtures, malformed inputs, image loading, view modes and animation seeking.

## Upstream project notes

The following text describes the original RMS editor and its contributors. For this fork, use the build instructions above.

# Reteras Model Studio
This repository contains the sourcecode for the Reteras Model Studio application, which is available for download on the Hive Workshop.
![Image of ReterasModelStudio](https://www.hiveworkshop.com/data/ratory-images/159/159964-e1b13fddb241fe69a198f443b00b1637.png)
[![GAMEPLAY VIDEO](http://img.youtube.com/vi/kerN0cRhSAo/0.jpg)](http://www.youtube.com/watch?v=kerN0cRhSAo)

Reteras Model Studio is a Java-based Warcraft III model file editor that supports both the legacy 2003 MDX model format and game as well as the new Warcraft III Reforged MDX model files.

# Building
1. Download an IDE that supports gradle. For this project I suggest Eclipse 2018-09. (https://www.eclipse.org/downloads/packages/release/2018-09/r)
2. Clone the repository from https://github.com/Retera/ReterasModelStudio.git (you can either download the ZIP, or use git)
3. Launch the downloaded Eclipse and follow the prompt to create an Eclipse workspace on any location on your hard drive separate from the ReterasModelStudio repository
4. In Eclipse, close the Welcome popup and go to File -> Import -> Gradle
5. This launches a wizard where you can choose to import the ReterasModelStudio project. In general it should be fine to use the default settings, including the project's own gradle wrapper.
6. Press finish on the gradle import when you are ready. This should load a view with the code on the left. After a few seconds, if all is well, indications of any red X boxes or other compile errors should go away.
8. Find the file in the retera-jwc3-matrixeater sub project located at src/com.matrixeater.src called MainFrame.java and double click this to open it.
9. Press the green play button in the top toolbar, and choose "Java Application" in the popup window.

If all is well, this should launch a locally compiled build of Retera Model Studio where you have full code access and can change any program behavior that you would like.

# Credits
(More details are available in Help -> About inside the program itself)

## Ghostwolf (http://github.com/flowtsohg/)
 - OpenGL rendering logic for Warcraft III model files (from mdx-m3-viewer)
 - Reforged MDX specifications for adding Reforged support
 - Other tips & suggestions for handling WC3 MDX files and rendering

## DrSuperGood (https://github.com/DrSuperGood)
 - blp-iio-plugin, foundational for this program to load BLP format
 - Java-only MPQ parser for legacy game data loading
 - JCASC for Reforged game data loading

## Oger-Lord (https://github.com/OgerLord)
 - Java-only MDX parser for loading legacy models (upgraded by Retera to be feature complete and support Reforged MDX models)
 - Java-only TGA parser

## Golden Gnu (https://github.com/GoldenGnu/)
 - Java-only DDS parser

## PitzerMike
 - Warcraft III object data parsing in C++ which Retera ported to Java to help preview in-game units for quick browsing to find models
 
## seanrowens (https://github.com/seanrowens)
 - OBJ parser for java

## twilac
 - Feature improvements
 - Some code reorganization on 0.05.
 - Maintaining a newer and very different fork of Retera Model Studio, which is now available at https://github.com/tw1lac/ReterasModelStudio/releases (Very cool!)
 
## BogdanW3
 - Some bugfixes (see GitHub Contributors)

## Testers & Idea Guys
Hayate, CanFight, Unryze, Rigborn, Jaccouille, Max, Mayday, Deolrin, Templier777, Macadamia, Mechanic, Moonman, P4RI4H, Razorclaw_X, all the people who posted on the Retera Model Studio Reforged thread on Hiveworkshop, and the growing list of people who joined the Retera Model Studio Users Group discord server that I created to motivate myself to start getting more bugs fixed.

## Special Mentions
Shadow Daemon: BLP lab command line version for certain automated tasks (now mostly phased out and replaced with DrSuperGood BLP plugin)
Terai Atsuhiro and Jay Warrick: Original Matrix Eater's tabbing system, which I originally found on a StackOverflow post they had made (now replaced by InfoNode Docking Windows)
LWJGL: Used for java OpenGL bindings
TimoHanisch, Deaod, and contributors to JStormLib on GitHub: used for MPQ parsing in past versions of the program (now phased out and replaced with DrSuperGood MPQ)
Deaod: Warcraft III unit data parser made for his ODE JNGP plugin, which was used for the unit previewing logic (now mostly phased out and replaced with Java port of PitzerMike's code)

