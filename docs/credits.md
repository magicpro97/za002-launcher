# Credits

Third-party media bundled in the APK.

- `vf3_model_yellow.webp`, `vf3_model_white.webp`, `vf3_model_black.webp`, `vf3_model_red.webp`,
  `vf3_model_blue.webp` — Vehicle render: carimage.dev (meterapp), VinFast VF3 rear view, generated
  for this project. One geometry repainted per colour, so the car pane's swatches swap the drawable.

## Object detection model

- `app/src/main/assets/ssd-mobilenet-v1-300-int8.tflite` — 4,183,312 B, sha256
  `e4b118e5e4531945de2e659742c7c590f7536f8d0ed26d135abcfe83b4779d13`. SSD MobileNet V1 (COCO,
  quantized int8, 300x300 input, 10 detections, NMS post-process op inside the graph). Downloaded
  from TensorFlow's hosted TFLite sample
  <https://storage.googleapis.com/download.tensorflow.org/models/tflite/coco_ssd_mobilenet_v1_1.0_quant_2018_06_29.zip>
  (`detect.tflite` inside that zip). Licence: Apache-2.0, TensorFlow models
  <https://www.apache.org/licenses/LICENSE-2.0>. Shipped unmodified, well under the 8 MB limit.

## Detection evidence photos (androidTest assets only, not in the APK)

Bundled in `app/src/androidTest/assets/`, all CC0. They feed `DetectEvidenceTest`, whose output is
`docs/detect-person.png`, `docs/detect-2wheel.png`, `docs/detect-4wheel.png` and `docs/detect-ms.txt`.

- `pedestrian.jpg` (387,718 B) — "Woman are walking the pedestrian crossing … Stadhouderskade",
  Fons Heijnsbroek, CC0:
  <https://commons.wikimedia.org/wiki/File:2023_Amsterdam_poto_-_Woman_are_walking_the_pedestrian_crossing_over_the_city_road_Stadhouderskade_in_early_Spring_sunlight;_free_download_photo_in_high_resolutions_by_Fons_Heijnbroek_,_street_photography_in_The_Netherlands,_CCO.jpg>
- `motorcycle.jpg` (390,964 B) — "Ho Chi Minh City street scooters", Balon Greyjoy, CC0:
  <https://commons.wikimedia.org/wiki/File:20190923_Ho_Chi_Minh_City_street_scooters.jpg>
- `car.jpg` (292,583 B) — "2005 car traffic in Taipei", Syced, CC0:
  <https://commons.wikimedia.org/wiki/File:2005_car_traffic_in_Taipei.jpg>
