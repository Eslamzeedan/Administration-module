"""Show the single Administration entry to people who arranged their own desk before 4.2.1."""
from eup_administration.navigation import show_on_saved_desks


def execute():
    show_on_saved_desks()
