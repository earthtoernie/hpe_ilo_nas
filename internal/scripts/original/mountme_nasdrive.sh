#!/bin/bash

cryptsetup luksOpen /dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<PRIMARY_SSD_SERIAL> nasdrive
mount /dev/mapper/nasdrive /mnt/nasdrive
