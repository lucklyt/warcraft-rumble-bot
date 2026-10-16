# Build-time disk-image layout only; never shipped inside the application.
import os

application = defines['application']
files = [application]
symlinks = {'Applications': '/Applications'}
background = defines['background']
icon = defines['icon']
format = 'UDZO'
filesystem = 'HFS+'
window_rect = ((120, 120), (760, 480))
icon_locations = {os.path.basename(application): (210, 248), 'Applications': (550, 248)}
icon_size = 86
text_size = 13
show_status_bar = False
show_tab_view = False
show_toolbar = False
show_pathbar = False
show_sidebar = False
arrange_by = None
default_view = 'icon-view'
include_icon_view_settings = True
include_list_view_settings = False
