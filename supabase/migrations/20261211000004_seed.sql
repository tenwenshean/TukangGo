-- Services and price ranges (RM). Edit freely; the apps read these live.
-- requires_licence: workers only get these jobs after an admin adds the licence code to their profile.
--   plumb = certified plumber card, st = Energy Commission wireman cert, ac = aircon technician cert,
--   cidb = CIDB Green Card, gdl = lorry driving licence (GDL)

insert into public.service_categories (id, name, icon, sort) values
  ('plumb', 'Plumbing', 'plumbing', 1),
  ('elec', 'Electrical', 'electrical', 2),
  ('clean', 'Cleaning', 'cleaning', 3),
  ('move', 'Moving', 'moving', 4),
  ('ac', 'Aircon', 'aircon', 5),
  ('handy', 'Handyman', 'handyman', 6),
  ('reno', 'Renovation', 'renovation', 7),
  ('paint', 'Painting', 'painting', 8)
on conflict (id) do nothing;

insert into public.job_types (category_id, name, min_price, max_price, requires_licence) values
  ('plumb', 'Leaking pipe / tap', 50, 80, null),
  ('plumb', 'Clogged sink or toilet', 45, 65, null),
  ('plumb', 'Replace main water pipe', 155, 235, 'plumb'),
  ('elec', 'Replace light or fan', 50, 80, null),
  ('elec', 'Fix power trip', 60, 90, 'st'),
  ('elec', 'Add power socket', 70, 105, 'st'),
  ('clean', 'House cleaning, 3 hrs', 75, 115, null),
  ('clean', 'Move-out deep clean', 185, 285, null),
  ('clean', 'Sofa shampoo', 100, 155, null),
  ('move', 'Van, single items', 60, 90, null),
  ('move', 'Small lorry + 1 helper', 130, 195, 'gdl'),
  ('move', 'Furniture assembly', 70, 105, null),
  ('ac', 'Aircon wash (1 unit)', 70, 105, null),
  ('ac', 'Not cooling check', 50, 80, null),
  ('ac', 'Gas top-up', 100, 155, 'ac'),
  ('handy', 'Mount TV / shelf', 60, 90, null),
  ('handy', 'Door lock repair', 50, 80, null),
  ('handy', 'Curtain rail install', 50, 80, null),
  ('reno', 'Floor tiling (per room)', 385, 585, 'cidb'),
  ('reno', 'Plaster ceiling repair', 510, 780, 'cidb'),
  ('reno', 'Wall hacking', 300, 455, 'cidb'),
  ('paint', 'Touch-up walls', 100, 155, null),
  ('paint', 'One room repaint', 300, 455, null),
  ('paint', 'Exterior / roof paint', 765, 1170, 'cidb');
