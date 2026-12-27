#!/bin/bash

rsync -av --delete --info=progress2 /mnt/nasdrive/windows_backup/ /mnt/backupdrive/windows_backup/
