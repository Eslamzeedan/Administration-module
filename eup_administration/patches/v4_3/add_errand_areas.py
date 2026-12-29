"""Offer a starting list of areas once; managers change or delete it freely afterwards."""
from eup_administration.errand_areas import add_starting_areas


def execute():
    add_starting_areas()
