#!/bin/bash

rsync -av --delete --info=progress2 /mnt/nasdrive/stuff/ /mnt/backupdrive/stuff/
