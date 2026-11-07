/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License") +  you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.openmeetings.service.room;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Pins the DEFAULT camera picture size a participant sends: 240x180 (owner
 * decision 2026-11-07; stock OpenMeetings ships 120x90).
 *
 * OpenMeetings has no administrator setting for this. The default is the
 * option marked {@code selected} in the camera-size drop-down of the room page
 * template {@code VideoSettings.html}; {@code settings.js} {@code _load()} copies
 * that option into the browser's own saved settings the first time a browser
 * has none, and from then on the browser keeps whatever its person chose. So
 * moving the {@code selected} attribute is the whole change, and nothing at
 * runtime would notice if a later merge from upstream moved it back: the room
 * would simply start sending 120x90 again (and every participant clip, every
 * composite tile and every Attention-analysis clip with it).
 *
 * The two files live in {@code openmeetings-web}, not in this module, so the
 * test reads them from the source tree, found by walking up from this
 * module's directory. A tree that does not contain them FAILS the test (it is
 * never skipped: the image build gate treats a skipped test as a protection
 * that is not there).
 *
 * NAMED {@code Test*} ON PURPOSE (the surefire config only runs such classes) and
 * listed in docker/Dockerfile's test-gate pin list.
 */
class TestCameraDefaultResolution {
	private static final String WEB_HTML = "openmeetings-web/src/main/java/org/apache/openmeetings/web/room/VideoSettings.html";
	private static final String SETTINGS_JS = "openmeetings-web/src/main/front/src/settings/settings.js";

	private static final int DEFAULT_WIDTH = 240;
	private static final int DEFAULT_HEIGHT = 180;
	/** The "fixed video pod" display size default in settings.js (a viewer-side layout preference, not the sent size). */
	private static final int FIXED_POD_WIDTH = 120;
	private static final int FIXED_POD_HEIGHT = 90;

	private static final Pattern OPTION = Pattern.compile("<option\\b([^>]*)>([^<]*)</option>");
	private static final Pattern ATTR_WIDTH = Pattern.compile("data-width=\"(\\d+)\"");
	private static final Pattern ATTR_HEIGHT = Pattern.compile("data-height=\"(\\d+)\"");

	private record Opt(String value, int width, int height, boolean selected, String label) {}

	private static Path repoRoot() {
		Path dir = Path.of(System.getProperty("basedir", ".")).toAbsolutePath();
		for (Path p = dir; p != null; p = p.getParent()) {
			if (Files.isRegularFile(p.resolve(WEB_HTML))) {
				return p;
			}
		}
		throw new AssertionError("Could not find " + WEB_HTML + " above " + dir
				+ " -- this test reads the room page template from the source tree and must not be skipped");
	}

	private static String read(String relative) throws IOException {
		return Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
	}

	/** The options of the one {@code cam-resolution} select of the room page template. */
	private static List<Opt> camResolutionOptions() throws IOException {
		String html = read(WEB_HTML);
		Matcher select = Pattern.compile("<select\\b[^>]*\\bcam-resolution\\b[^>]*>(.*?)</select>", Pattern.DOTALL).matcher(html);
		assertTrue(select.find(), "VideoSettings.html has no cam-resolution select");
		String block = select.group(1);
		assertFalse(select.find(), "VideoSettings.html has more than one cam-resolution select");
		List<Opt> res = new ArrayList<>();
		Matcher o = OPTION.matcher(block);
		while (o.find()) {
			String attrs = o.group(1);
			Matcher w = ATTR_WIDTH.matcher(attrs);
			Matcher h = ATTR_HEIGHT.matcher(attrs);
			Matcher v = Pattern.compile("\\bvalue=\"([^\"]*)\"").matcher(attrs);
			assertTrue(w.find() && h.find() && v.find(), "option without value/data-width/data-height: " + attrs);
			res.add(new Opt(v.group(1), Integer.parseInt(w.group(1)), Integer.parseInt(h.group(1))
					, attrs.contains("selected"), o.group(2).trim()));
		}
		assertTrue(res.size() >= 10, "cam-resolution select lost options: " + res.size());
		return res;
	}

	@Test
	void defaultCameraSizeIsTheOneSelectedOption240x180() throws IOException {
		List<Opt> selected = camResolutionOptions().stream().filter(Opt::selected).toList();
		assertEquals(1, selected.size(), "exactly one camera size must be marked selected: " + selected);
		Opt def = selected.get(0);
		assertEquals(DEFAULT_WIDTH, def.width(), "default camera width: " + def);
		assertEquals(DEFAULT_HEIGHT, def.height(), "default camera height: " + def);
		assertTrue(def.label().startsWith(DEFAULT_WIDTH + "x" + DEFAULT_HEIGHT)
				, "the visible label must say the same size as the data attributes: " + def);
	}

	@Test
	void everyOptionLabelAgreesWithItsDataAttributes() throws IOException {
		for (Opt o : camResolutionOptions()) {
			assertTrue(o.label().startsWith(o.width() + "x" + o.height()), "label and data-width/height disagree: " + o);
		}
	}

	@Test
	void browserDefaultIsReadFromTheSelectedOptionNotHardCoded() throws IOException {
		String js = read(SETTINGS_JS);
		int start = js.indexOf("function _load()");
		int end = js.indexOf("function _save(", start);
		assertTrue(start >= 0 && end > start, "settings.js: _load() not found where expected");
		String load = js.substring(start, end);
		// the first-run video size must come from the selected option of the select above ...
		assertTrue(load.contains("$('#video-settings .cam-resolution option:selected').data()"), "_load() no longer reads the selected option:\n" + load);
		assertTrue(load.contains("width: _res.width") && load.contains("height: _res.height")
				, "_load() no longer takes the video width/height from the selected option:\n" + load);
		// ... and the s.video default must not carry a literal size that would override it
		Matcher video = Pattern.compile("s\\.video\\s*=\\s*\\{(.*?)\\};", Pattern.DOTALL).matcher(load);
		assertTrue(video.find(), "_load(): s.video default not found");
		assertFalse(Pattern.compile("(width|height)\\s*:\\s*\\d").matcher(video.group(1)).find()
				, "_load(): s.video default has a literal width/height: " + video.group(1));
	}

	@Test
	void fixedPodDefaultIsAViewerPreferenceAndStillAValidOption() throws IOException {
		// "fixed video pod" (a person's choice to force every tile to one display size) starts at 120x90 and is
		// deliberately NOT tied to the sent size: it only matters once someone ticks the box. It must stay one of
		// the options, or the viewer's drop-down would fall back to the (selected) 240x180 option on the page.
		String load = read(SETTINGS_JS);
		Matcher m = Pattern.compile("s\\.fixed\\s*=\\s*\\{[^}]*width:\\s*(\\d+)[^}]*height:\\s*(\\d+)", Pattern.DOTALL).matcher(load);
		assertTrue(m.find(), "settings.js: s.fixed default not found");
		assertEquals(FIXED_POD_WIDTH, Integer.parseInt(m.group(1)));
		assertEquals(FIXED_POD_HEIGHT, Integer.parseInt(m.group(2)));
		assertTrue(camResolutionOptions().stream().anyMatch(o -> o.width() == FIXED_POD_WIDTH && o.height() == FIXED_POD_HEIGHT)
				, "the fixed-pod default size is not one of the camera size options");
	}
}
