import io
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/templates/extract-template-asset"))
import crop_template as crop


class CropGeometryTest(unittest.TestCase):
    def resolve(self, region, anchor="left", y="top", size=(1920, 1080)):
        args = SimpleNamespace(region=region, anchor=anchor, anchor_y=y)
        return crop.resolve(args, *size)

    def test_odd_coordinates_and_sizes_round_toward_positive_infinity(self):
        self.assertEqual(self.resolve((101, 101, 21, 21)), (51, 51, 11, 11))
        self.assertEqual(self.resolve((-3, -1, 1, 3)), (-1, 0, 1, 2))
        self.assertEqual(self.resolve((100, 100, 20, 20)), (50, 50, 10, 10))

    def test_odd_horizontal_and_vertical_borders_round_up(self):
        self.assertEqual(crop.game_area(1921, 1080), (1, 0, 1920, 1080))
        self.assertEqual(crop.game_area(1920, 1081), (0, 1, 1920, 1080))
        self.assertEqual(crop.game_area(2521, 1080), (1, 0, 2520, 1080))

    def test_layout_boundaries_and_fractional_game_size(self):
        self.assertEqual(crop.game_area(2160, 1080), (120, 0, 1920, 1080))
        self.assertEqual(crop.game_area(2161, 1080), (0, 0, 2161, 1080))
        self.assertEqual(crop.game_area(2520, 1080), (0, 0, 2520, 1080))
        self.assertEqual(crop.game_area(1288, 900), (0, 88, 1288, 725))

    def test_center_right_and_bottom_anchors(self):
        self.assertEqual(self.resolve((-199, -101, 91, 61), "center", "bottom"), (541, 670, 46, 31))
        self.assertEqual(self.resolve((-590, 180, 190, 120), "right"), (985, 90, 95, 60))

    def test_wide_edge_anchors_depend_on_layout(self):
        self.assertEqual(self.resolve((50, 120, 20, 40), "left-edge", size=(2400, 1080)), (111, 60, 10, 20))
        self.assertEqual(self.resolve((-300, 120, 20, 40), "right-edge", size=(2400, 1080)), (1365, 60, 10, 20))
        self.assertEqual(self.resolve((-300, 120, 20, 40), "right-edge"), (1130, 60, 10, 20))

    def test_capture_is_scaled_before_cropping_the_game(self):
        geo = crop.capture_geometry((2560, 1080))
        self.assertEqual(geo.size, (1707, 720))
        self.assertEqual(geo.crop, (13, 0, 1680, 720))
        self.assertEqual(crop.capture_geometry((1921, 1080)).crop, (1, 0, 1280, 720))

    def test_tablet_split_screen_uses_physical_window_offset_once(self):
        geo = crop.capture_geometry((3040, 1904), (1037, 97, 2003, 1796))
        self.assertEqual(geo.size, (1943, 1217))
        self.assertEqual(geo.crop, (663, 276, 1280, 720))

    def test_normalized_input_preserves_pixels_and_cli_origin(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "frame.png"
            frame = crop.Image.new("RGB", (1280, 720))
            frame.putpixel((51, 51), (23, 45, 67))
            frame.save(path)
            argv = ["crop_template.py", str(path), "--region", "101,101,21,21", "--template", "0,0,11,11",
                    "--click-y", "105", "--out-dir", tmp]
            with mock.patch.object(sys, "argv", argv), mock.patch.object(sys, "stdout", io.StringIO()) as stdout:
                crop.main()
            with crop.Image.open(Path(tmp) / "frame-template.png") as result:
                self.assertEqual(result.size, (11, 11))
                self.assertEqual(result.getpixel((0, 0)), (23, 45, 67))
            self.assertIn("match x in script coords: 101", stdout.getvalue())

    def test_match_frame_uses_original_window_for_wide_edges_without_cropping_twice(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "frame.png"
            frame = crop.Image.new("RGB", (1440, 720))
            frame.putpixel((86, 0), (23, 45, 67))
            frame.save(path)
            argv = ["crop_template.py", str(path), "--region", "0,0,20,20", "--anchor", "left-edge",
                    "--match-frame", "3201,1600", "--out-dir", tmp]
            with mock.patch.object(sys, "argv", argv), mock.patch.object(sys, "stdout", io.StringIO()):
                crop.main()
            with crop.Image.open(Path(tmp) / "frame-region.png") as result:
                self.assertEqual(result.getpixel((0, 0)), (23, 45, 67))
            self.assertEqual(crop.capture_geometry(frame.size).crop, (80, 0, 1280, 720))

    def test_match_frame_rejects_inconsistent_geometry_before_writing(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "frame.png"
            crop.Image.new("RGB", (1440, 720)).save(path)
            argv = ["crop_template.py", str(path), "--region", "0,0,20,20", "--out-dir", tmp, "--match-frame"]
            for args, reason in ((["1920,1080"], "match frame size"), (["3201"], "positive W,H"),
                                 (["0,720"], "positive W,H"), (["3201,1600", "--window", "0,0,1440,720"], "--window")):
                with self.subTest(args=args), mock.patch.object(sys, "argv", argv + args), \
                        mock.patch.object(sys, "stderr", io.StringIO()) as errors, self.assertRaises(SystemExit):
                    crop.main()
                self.assertIn(reason, errors.getvalue().split("error: ")[-1])
            self.assertEqual(list(Path(tmp).iterdir()), [path])

    def test_windowed_crop_is_taken_from_the_resized_display(self):
        import cv2
        import numpy as np
        pixels = np.random.default_rng(1049).integers(0, 256, (1080, 1921, 3), dtype=np.uint8)
        src = crop.Image.fromarray(pixels)
        resized = cv2.resize(pixels, (1281, 720), interpolation=cv2.INTER_AREA)
        actual = crop.game_image(src, crop.capture_geometry(src.size))
        np.testing.assert_array_equal(np.asarray(actual), resized[:, 1:1281])

    def test_invalid_boxes_cannot_write_a_padded_result(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "frame.png"
            crop.Image.new("RGB", (1280, 720)).save(path)
            argv = ["crop_template.py", str(path), "--out-dir", tmp]
            for args in (["--region", "100,100,20,20", "--template", "1,1,10,10"],
                         ["--region", "2550,100,20,20"],
                         ["--region", "100,100,20,20", "--window", "1,0,1280,720"]):
                with self.subTest(args=args), mock.patch.object(sys, "argv", argv + args), \
                        mock.patch.object(sys, "stderr", io.StringIO()) as errors:
                    with self.assertRaises(SystemExit):
                        crop.main()
                    self.assertIn("outside", errors.getvalue())
                    self.assertEqual(list(Path(tmp).iterdir()), [path])

    def test_invalid_window_and_template_boxes_are_rejected(self):
        for box in ((-1, 0, 10, 10), (0, 0, 0, 2), (0, 0, 101, 10), (0, 90, 10, 11), (1, 2, 3)):
            with self.subTest(box=box), self.assertRaises(ValueError):
                crop.require_inside(box, (100, 100))
        crop.require_inside((99, 99, 1, 1), (100, 100))


if __name__ == "__main__":
    unittest.main()
